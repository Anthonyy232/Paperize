# Readable crash locations; libraries bring their own rules
-keepattributes SourceFile,LineNumberTable

# Debug and verbose logs
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
