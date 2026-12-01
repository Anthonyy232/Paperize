# Readable crash locations; libraries bring their own rules
-keepattributes SourceFile,LineNumberTable

-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
