# 品味 WebView 外壳：当前 minifyEnabled=false，规则仅预留。
# WebView 内 JS 与原生无反射桥接，若将来开启混淆再补 keep 规则。
-keep class com.truegrid.pinwei.** { *; }
