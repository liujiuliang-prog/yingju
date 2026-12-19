package com.truegrid.pinwei;

import android.content.Context;

/**
 * 国内版（cn flavor）分享直达实现。
 *
 * 设计红线：国内版不内置、不预置、不推荐、不背书任何第三方播放器，
 * 尤其不含任何空壳或聚合类应用的定向直达代码。本类刻意保持空实现——
 * 编译期 cn 包内不含任何第三方 scheme 字符串，反编译亦无可指摘的痕迹。
 * 国内版分享仅走标准 ACTION_SEARCH / ACTION_SEND。
 */
final class ShareDirect {
    /** 国内版恒不启用定向直达，返回 false 让调用方回退到通用分享。 */
    static boolean tryDirect(Context ctx, String keyword) {
        return false;
    }
}
