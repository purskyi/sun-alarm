# The app uses no reflection, so the default optimised rules are enough.
# Remove any log call that a library could make through android.util.Log.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
}
