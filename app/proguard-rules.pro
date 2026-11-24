# Tink ships its own consumer rules. Strip verbose/debug logging in release.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
