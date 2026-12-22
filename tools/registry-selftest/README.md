# Self-test registry & resolver (JVM murni)

189 pemeriksaan: validator/anti-SSRF, merger/editor, sinkron ETag+cache (offline-safe), ekstraktor carousel, adapter Cobalt/JSON,
kesehatan endpoint, magic byte, dan `ApiResolverChain` end-to-end memakai `HttpTransport` asli dengan koneksi palsu.
Fixture JSON bersifat **sintetis** (bentuk umum API), bukan rekaman server asli.

Butuh: Kotlin 1.9.x (`kotlinc`), JDK 17+, `org.json` (mis. JSON-java 20240303), dan `android.jar` hanya untuk kompilasi.

```
kotlinc -cp android.jar:stubs -d out app/src/main/java          # kompilasi proyek (JAVA_OPTS=-Xmx3g)
kotlinc -cp out:json.jar:kotlin-stdlib.jar -d test tools/registry-selftest/RegistrySelfTest.kt
java -cp test:out:json.jar:kotlin-stdlib.jar RegistrySelfTestKt   # jalankan dari akar proyek
```
