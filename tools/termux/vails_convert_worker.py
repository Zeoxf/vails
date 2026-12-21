#!/usr/bin/env python3
"""Worker Converter Vails. Termux: pkg install python ffmpeg; termux-setup-storage
python vails_convert_worker.py /storage/emulated/0/Vails/bridge"""
import json, os, re, subprocess, sys, time

AUDIO = {"m4a": ["aac"], "aac": ["aac"], "mp3": ["libmp3lame"], "ogg": ["libvorbis"],
         "opus": ["libopus"], "wav": ["pcm_s16le"], "flac": ["flac"]}
VIDEO = {"mp4", "mkv", "mov", "webm"}
NAME = re.compile(r"^(input|output)\.[a-z0-9]{1,8}$")


def command(src, dst, ext, p):
    num = {k: int(v) for k, v in p.items() if str(v).isdigit()}
    a = ["ffmpeg", "-nostdin", "-y", "-loglevel", "error"]
    if "clip_in_ms" in num:
        a += ["-ss", str(num["clip_in_ms"] / 1000)]
    a += ["-i", src]
    if "clip_out_ms" in num:
        a += ["-t", str((num["clip_out_ms"] - num.get("clip_in_ms", 0)) / 1000)]
    if p.get("strip") == "1":
        a += ["-map_metadata", "-1", "-map_chapters", "-1"]
    if ext in AUDIO:
        a += ["-vn", "-c:a", AUDIO[ext][0]]
        if "audio_kbps" in num:
            a += ["-b:a", "%dk" % num["audio_kbps"]]
    elif ext in VIDEO:
        vf = []
        if "max_height" in num:
            vf.append("scale=-2:'trunc(min(%d,ih)/2)*2'" % num["max_height"])
        if "fps" in num:
            vf.append("fps=%d" % num["fps"])
        if vf:
            a += ["-vf", ",".join(vf)]
        a += ["-c:v", "libvpx-vp9" if ext == "webm" else "libx264", "-pix_fmt", "yuv420p"]
        a += ["-c:a", "libopus" if ext == "webm" else "aac"]
        if "video_kbps" in num:
            a += ["-b:v", "%dk" % num["video_kbps"]]
    else:
        raise ValueError("format tidak didukung")
    return a + [dst]


def status(out, job_id, state, progress=0, message="", output=""):
    os.makedirs(out, exist_ok=True)
    tmp = os.path.join(out, "status.json.tmp")
    with open(tmp, "w") as f:
        json.dump({"schemaVersion": 1, "jobId": job_id, "state": state,
                   "progress": progress, "message": message, "output": output}, f)
    os.replace(tmp, os.path.join(out, "status.json"))


def run(base, job_id):
    folder = os.path.join(base, "inbox", job_id)
    out = os.path.join(base, "outbox", job_id)
    try:
        with open(os.path.join(folder, "job.json")) as f:
            job = json.load(f)
        if job.get("type") != "convert.media":
            return
        src, dst = job["input"], job["output"]
        if not (NAME.match(src) and NAME.match(dst)):
            raise ValueError("nama berkas tidak sah")
        args = command(os.path.join(folder, "in", src), os.path.join(out, dst), dst.split(".")[1], job.get("params", {}))
        status(out, job_id, "running")
        proc = subprocess.Popen(args)
        beat = 0
        while proc.poll() is None:
            time.sleep(1)
            if not os.path.isdir(folder):  # dibatalkan dari app
                proc.kill()
                proc.wait()
                return
            beat += 1
            status(out, job_id, "running", 0, "%d dtk" % beat)
        if proc.returncode:
            raise ValueError("ffmpeg kode %d" % proc.returncode)
        status(out, job_id, "done", 100, "selesai", dst)
    except (OSError, ValueError, KeyError) as e:
        if os.path.isdir(folder):
            status(out, job_id, "error", 0, str(e)[:200])


def main(base):
    inbox = os.path.join(base, "inbox")
    print("Worker aktif:", base)
    while True:
        for job_id in sorted(os.listdir(inbox)) if os.path.isdir(inbox) else []:
            done = os.path.join(base, "outbox", job_id, "status.json")
            if re.match(r"^job-[a-f0-9]{16}$", job_id) and os.path.isfile(os.path.join(inbox, job_id, "job.json")) and not os.path.exists(done):
                run(base, job_id)
        time.sleep(2)


if __name__ == "__main__":
    main(sys.argv[1])
