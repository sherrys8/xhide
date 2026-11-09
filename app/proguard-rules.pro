# Phase 1 is shrink-only: remove unused classes, skip obfuscation. Both the DexResolve cache keys
# (runtime KProperty names of the delegate properties, see DexDelegate.kt) and the libxposed entry
# (loaded by name from java_init.list) rely on names staying stable. Obfuscation can only be
# verified on device, so it is a separate phase behind a device-proven checkpoint.
-dontobfuscate

# Keep line numbers so device crash stacks still point into this module.
-keepattributes SourceFile,LineNumberTable
