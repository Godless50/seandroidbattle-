# Keep Entry Activity & XML-inflated custom Views
-keep public class ru.seabattle.lan.MainActivity { *; }
-keep public class ru.seabattle.lan.ui.BoardView {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}
-keep public class ru.seabattle.lan.ui.OceanBackgroundView {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# Repackage & obfuscate internal classes aggressively
-repackageclasses 'o'
-allowaccessmodification

# Suppress harmless OkHttp optional dependency warnings
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
