#!/data/data/com.termux/files/usr/bin/bash
# Vails Termux Bridge worker (fetch.media). Memproses inbox/<jobId>/job.json -> outbox/<jobId>/status.json + hasil.
#
# Prasyarat (Termux):  pkg install jq python ffmpeg   &&   pip install -U yt-dlp
# Jalankan:            bash vails-worker.sh            (loop terus; Ctrl+C untuk berhenti)
#                      bash vails-worker.sh --once     (proses job yang ada lalu keluar; untuk uji)
# Folder bridge:       VAILS_BRIDGE=/path/ke/bridge bash vails-worker.sh
#
# Keamanan: job.json dan url.txt diperlakukan sebagai DATA. Hanya type "fetch.media", masukan "url.txt", URL https saja;
# yt-dlp dipanggil dengan argumen terpisah (bukan sh -c), --ignore-config, --no-exec, dan "--" sebelum URL.
set -u

BASE="${VAILS_BRIDGE:-/storage/emulated/0/Android/data/com.vails.core/files/bridge}"
INBOX="$BASE/inbox"
OUTBOX="$BASE/outbox"
TIMEOUT_SEC="${VAILS_TIMEOUT:-540}"      # < batas tunggu aplikasi (10 menit)
POLL_SEC=2
ONCE=0; [ "${1:-}" = "--once" ] && ONCE=1

for bin in jq yt-dlp; do
  command -v "$bin" >/dev/null 2>&1 || { echo "Butuh '$bin' (lihat prasyarat di atas)"; exit 1; }
done
[ -d "$INBOX" ] || { echo "Folder tidak ditemukan: $INBOX"; echo "Atur VAILS_BRIDGE (lihat docs/BRIDGE.md soal Android 11+)"; exit 1; }
mkdir -p "$OUTBOX"

# status <jobId> <state> <progress> <message> [output]   (atomik: tmp -> mv)
status() {
  local id="$1" state="$2" prog="$3" msg="$4" out="${5:-}" dir="$OUTBOX/$1"
  mkdir -p "$dir"
  jq -n --arg id "$id" --arg st "$state" --argjson p "${prog:-0}" --arg m "${msg:0:400}" --arg o "$out" \
    '{schemaVersion:1, jobId:$id, state:$st, progress:$p, message:$m} + (if $o != "" then {output:$o} else {} end)' \
    > "$dir/status.json.tmp" && mv -f "$dir/status.json.tmp" "$dir/status.json"
}

already_handled() { [ -f "$OUTBOX/$1/status.json" ]; }

process() {
  local jobdir="$1" id; id="$(basename "$jobdir")"
  [[ "$id" =~ ^job-[a-f0-9]{16}$ ]] || return 0
  already_handled "$id" && return 0
  local job="$jobdir/job.json"
  [ -f "$job" ] || return 0

  local type input
  type="$(jq -r '.type // ""' "$job" 2>/dev/null)"; input="$(jq -r '.input // ""' "$job" 2>/dev/null)"
  if [ "$type" != "fetch.media" ]; then status "$id" error 0 "Jenis job tidak didukung worker ini: ${type:0:40}"; return 0; fi
  if [ "$input" != "url.txt" ]; then status "$id" error 0 "Masukan harus url.txt"; return 0; fi

  local url; url="$(head -n1 "$jobdir/in/url.txt" 2>/dev/null | tr -d '\r')"
  if ! [[ "$url" =~ ^https://[^[:space:]]+$ ]] || [ "${#url}" -gt 2048 ]; then
    status "$id" error 0 "URL tidak valid (hanya https)"; return 0
  fi

  local out="$OUTBOX/$id"; mkdir -p "$out"
  status "$id" running 0 "Memulai yt-dlp…"
  echo "[$id] $url"

  local fmt='b[ext=mp4]/b'
  command -v ffmpeg >/dev/null 2>&1 && fmt='bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/b'
  local last=-1 line pct log="$out/.ytdlp.log"
  : > "$log"
  while IFS= read -r line; do
    printf '%s\n' "$line" >> "$log"
    if [[ "$line" == PROG\ * ]]; then
      pct="${line#PROG }"; pct="${pct//[^0-9.]/}"; pct="${pct%%.*}"
      if [[ "$pct" =~ ^[0-9]+$ ]] && [ "$pct" -ne "$last" ]; then last="$pct"; status "$id" running "$pct" "Mengunduh $pct%"; fi
    fi
  done < <(timeout "$TIMEOUT_SEC" yt-dlp --ignore-config --no-exec --no-playlist --newline --restrict-filenames \
              --max-filesize 1G -f "$fmt" --merge-output-format mp4 \
              --progress-template 'PROG %(progress._percent_str)s' \
              -o "$out/%(id).60s.%(ext)s" -- "$url" 2>&1)

  # Berkas hasil: berkas biasa terbesar yang bukan metadata/sisa unduhan, dengan nama polos aman.
  local result="" f name
  for f in "$out"/*; do
    [ -f "$f" ] || continue
    name="$(basename "$f")"
    case "$name" in status.json*|.ytdlp.log|*.part|*.ytdl|*.tmp) continue ;; esac
    [[ "$name" =~ ^[A-Za-z0-9._-]+$ ]] || continue
    if [ -z "$result" ] || [ "$(stat -c %s "$f")" -gt "$(stat -c %s "$out/$result")" ]; then result="$name"; fi
  done

  if [ -n "$result" ] && [ "$(stat -c %s "$out/$result")" -gt 1000 ]; then
    rm -f "$log"
    status "$id" done 100 "Selesai" "$result"
    echo "[$id] selesai: $result"
  else
    local why; why="$(grep -E '^(ERROR|WARNING)' "$log" 2>/dev/null | tail -n1)"
    rm -f "$log"
    status "$id" error 0 "${why:-yt-dlp gagal / tidak ada berkas hasil}"
    echo "[$id] gagal: ${why:-tanpa pesan}"
  fi
}

echo "Vails worker aktif. Bridge: $BASE"
while true; do
  for d in "$INBOX"/*/; do [ -d "$d" ] && process "${d%/}"; done
  [ "$ONCE" -eq 1 ] && break
  sleep "$POLL_SEC"
done
