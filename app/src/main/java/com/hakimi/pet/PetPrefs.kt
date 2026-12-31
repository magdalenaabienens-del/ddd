package com.hakimi.pet

import android.content.Context

object PetPrefs {
    private const val PREF_NAME = "hakimi_pet_prefs"

    fun isBounceEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean("bounce", true)

    fun setBounceEnabled(ctx: Context, value: Boolean) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean("bounce", value).apply()
    }

    fun isGravityEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean("gravity", false)

    fun setGravityEnabled(ctx: Context, value: Boolean) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean("gravity", value).apply()
    }

    fun getSizeDp(ctx: Context): Int =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getInt("size_dp", 160)

    fun setSizeDp(ctx: Context, dp: Int) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putInt("size_dp", dp).apply()
    }

    fun getAlphaPercent(ctx: Context): Int =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getInt("alpha_pct", 95)

    fun setAlphaPercent(ctx: Context, pct: Int) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putInt("alpha_pct", pct).apply()
    }
}
