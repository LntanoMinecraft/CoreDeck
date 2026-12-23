# CoreDeck R8 / ProGuard 混淆与压缩规则
-repackageclasses 'cd'
-allowaccessmodification
-keepattributes *Annotation*

# 仅保留启动入口 Activity，其余内部类全部参与混淆重命名与类重打包
-keep public class com.lntano.coredeck.MainActivity {
    public <init>();
}

-dontwarn kotlinx.coroutines.**
-dontwarn androidx.datastore.**
