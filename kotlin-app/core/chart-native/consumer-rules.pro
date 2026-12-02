# JNI 导出符号同时依赖声明类的全名与 native 方法名。
-keepnames class dev.nativeclients.harbor.core.chartnative.NativeChartBridge
-keepclassmembers class dev.nativeclients.harbor.core.chartnative.NativeChartBridge {
    native <methods>;
}
