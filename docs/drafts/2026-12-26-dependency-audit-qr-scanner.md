# Draft: rows for docs/licenses/dependency-audit.md (QR scanner, ADR-013)

All Android only; iOS reads QR codes with the system. Licences are from the POMs in the Gradle cache; the libyuv text is from its repository, the Checker Framework text from the jar.

| Item | Version | License | Shipped? | Verdict | Note |
|---|---|---|---|---|---|
| CameraX `androidx.camera:camera-{core,common,camera2,camera2-pipe,lifecycle,compose}`, `androidx.camera.viewfinder:viewfinder-{core,compose}`, `androidx.camera.featurecombinationquery:featurecombinationquery` | 1.7.0 | Apache-2.0; `camera-core` contains libyuv (BSD-3-Clause) | Android | Compatible | Two small native libraries per ABI. The libyuv notice is in the licences list |
| zxing-cpp `io.github.zxing-cpp:android` | 3.2.2 | Apache-2.0 | Android | Compatible | C++ reader with a Kotlin wrapper, 0.6 to 0.9 MB per ABI, 16 KB pages, keep rules in the AAR. Reads pictures from strangers: keep it on the newest version |
| Brought by CameraX: `androidx.concurrent:concurrent-futures-ktx` 1.1.0, `androidx.core:core-backported-fixes` 1.0.0, `androidx.exifinterface` 1.4.2, `kotlinx-coroutines-guava` 1.11.0, `com.google.guava:guava` 33.2.1 (android jar) with `failureaccess` 1.0.2, `com.google.dagger:dagger` 2.59, `javax.inject` 1, `jakarta.inject-api` 2.0.1, `auto-value-annotations` 1.6.3, `error_prone_annotations` 2.26.1, `jsr305` 3.0.2 | see left | Apache-2.0 | Android | Compatible | `listenablefuture` moves from 1.0 to the empty 9999.0, the class comes from Guava |
| `org.checkerframework:checker-qual` | 3.42.0 | MIT | Android | Compatible | Annotations of Guava. Its notice is in the licences list |
