# Muse 多账号管理器混淆规则
# 本工程无反射调用自有类、无序列化框架，默认规则足够。
# 保留 WebView JS 接口相关（如将来添加 @JavascriptInterface 需在此 keep）。
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
