# The app's own R8 rules. A library's (Room's among them) come with it.

# The failure log and a crash trace name an error by its class, so those names are never obfuscated.
-keepnames class * extends java.lang.Throwable
