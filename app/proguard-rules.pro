# Go mobile's generated torrent bindings are invoked by native code.
-keep class torrServer.** { *; }
-keep class go.** { *; }

# The CloudStream SDK and extension dependencies are covered by provider-engine consumer rules.
# Native VLC entry points also have consumer rules in the native-player module.
