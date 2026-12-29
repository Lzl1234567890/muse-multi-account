package com.lzl.musemulti.ui

import android.content.Context

/** 双语：中文 / English。hello 之后选，菜单里也能切，存本机。 */
object L {
    @Volatile var en: Boolean = false
        private set

    fun init(context: Context) {
        en = context.getSharedPreferences("lang", Context.MODE_PRIVATE)
            .getString("lang", "zh") == "en"
    }

    fun set(context: Context, english: Boolean) {
        en = english
        context.getSharedPreferences("lang", Context.MODE_PRIVATE).edit()
            .putString("lang", if (english) "en" else "zh").apply()
    }

    fun t(zh: String, en: String): String = if (this.en) en else zh
}
