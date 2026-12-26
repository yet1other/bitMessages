# R8 rules of the release build, on top of proguard-android-optimize.txt and what the libraries bring themselves
# (kotlinx.serialization, DataStore, KSafe, CameraX, zxing-cpp, Compose, Metro). Activities, services, receivers and the
# FileProvider are kept from the manifest. app/androidApp/check-minified.sh runs the crypto on the result.

# The source is open, so names hide nothing: without obfuscation a crash report is readable as it is. It is also what
# verifyReleaseApkHasNoDebugTools and strandedNotification (core:transport) go by: both look for a class by its name.
-dontobfuscate

# Bouncy Castle registers its algorithms by class name when the provider is made, and cryptography-kotlin asks it for them by
# algorithm name. One that is missing fails only when it is used, so the whole library stays. Its three provider packages alone
# would save 1.4 MB, and that would have to be proven again for each version.
-keep class org.bouncycastle.** { *; }

# Its LDAP certificate stores need JNDI, which Android does not have. Nothing here looks up a certificate.
-dontwarn javax.naming.**

# BlueFalconRadio.strandedNotification compares its simpleName: it must not be merged into another class.
-keep,allowshrinking class dev.bluefalcon.peripheral.android.AndroidNotificationCompletionAmbiguousException
