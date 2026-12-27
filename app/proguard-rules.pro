# The bundled engine calls into native libraries by class and method name.
-keep class com.yausername.** { *; }

# Commons Compress creates ZIP extra fields reflectively during engine extraction.
-keep,allowobfuscation class * implements org.apache.commons.compress.archivers.zip.ZipExtraField {
    public <init>();
}
