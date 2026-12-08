package com.example.myapplication

import android.content.Context

/** Stores the independent server and account settings for BEST and BEST2. */
object IptvServiceConfig {
    const val BEST = "best"
    const val BEST2 = "best2"
    const val DEFAULT_USER_AGENT = "IPTVSmartersPro/3.1.5"

    fun getUserAgent(context: Context): String {
        val reseller = RemotePanelManager.getResellerId(context)
        if (reseller.equals("eagle_tv", ignoreCase = true) ||
            context.packageName.equals("com.eagle.tv", ignoreCase = true)
        ) {
            return "EagleTv"
        }
        return try {
            val appName = context.getString(R.string.app_name)
                .replace(Regex("\\s+"), "")
                .trim()
            if (appName.isNotBlank()) appName else DEFAULT_USER_AGENT
        } catch (_: Exception) {
            DEFAULT_USER_AGENT
        }
    }

    fun displayName(serviceId: String): String {
        return if (serviceId == BEST2) "Templarios" else "StreamPlay"
    }

    fun getServiceDisplayName(context: Context, serviceId: String = activeServiceId(context)): String {
        val reseller = RemotePanelManager.getResellerId(context).lowercase()
        if (reseller == "dream" || context.packageName.equals("com.redon.tv", ignoreCase = true)) {
            val customName = RemotePanelManager.getActiveDnsName(context)
            if (!customName.isNullOrBlank()) {
                return customName
            }
        } else if (reseller == "suporte24") {
            return "PlayTV"
        }
        return displayName(serviceId)
    }

    fun isStreamPlayDisabled(context: Context): Boolean {
        return RemotePanelManager.getResellerId(context).equals("tv_fabio", ignoreCase = true)
    }

    fun isTemplariosDisabled(context: Context): Boolean {
        val reseller = RemotePanelManager.getResellerId(context)
        return reseller.equals("pereira_tv", ignoreCase = true) ||
            reseller.equals("godinho_tv", ignoreCase = true) ||
            reseller.equals("suporte24", ignoreCase = true) ||
            reseller.equals("dream", ignoreCase = true) ||
            reseller.equals("streamplay", ignoreCase = true) ||
            reseller.equals("appstreamplay", ignoreCase = true) ||
            context.packageName.equals("com.redon.tv", ignoreCase = true)
    }

    private const val PREFS = "iptv_login_prefs"
    private const val KEY_ACTIVE = "ACTIVE_SERVICE"
    private const val KEY_INITIALIZED = "MULTI_SERVICE_V1"
    private const val BEST_URL = "https://thebestplay.site"
    private const val PEREIRA_TV_BEST_URL = "https://pereiratv.com:443"
    private const val GODINHO_TV_BEST_URL = "https://godinho.site:443"
    private const val SUPORTE24_BEST_URL = "http://juveleoscp.xyz:8080"
    private const val DREAM_BEST_URL = "http://thedreamtv.site:80"
    private const val STREAMPLAY_BEST_URL = "https://ultrasjuveleo.xyz:443"
    private const val BEST2_URL = "http://gd.tugabest.xyz:8080"

    private fun hasCustomDefaultBestUrl(context: Context): Boolean {
        val reseller = RemotePanelManager.getResellerId(context)
        return reseller.equals("pereira_tv", ignoreCase = true) ||
            reseller.equals("godinho_tv", ignoreCase = true) ||
            reseller.equals("suporte24", ignoreCase = true) ||
            reseller.equals("dream", ignoreCase = true) ||
            reseller.equals("streamplay", ignoreCase = true) ||
            reseller.equals("appstreamplay", ignoreCase = true)
    }

    private fun defaultBestUrl(context: Context): String {
        val reseller = RemotePanelManager.getResellerId(context)
        return when {
            reseller.equals("pereira_tv", ignoreCase = true) -> PEREIRA_TV_BEST_URL
            reseller.equals("godinho_tv", ignoreCase = true) -> GODINHO_TV_BEST_URL
            reseller.equals("suporte24", ignoreCase = true) -> SUPORTE24_BEST_URL
            reseller.equals("dream", ignoreCase = true) -> DREAM_BEST_URL
            reseller.equals("streamplay", ignoreCase = true) || reseller.equals("appstreamplay", ignoreCase = true) -> STREAMPLAY_BEST_URL
            else -> BEST_URL
        }
    }
    private const val KEY_REMOTE_BEST_URL = "REMOTE_BEST_URL"
    private const val KEY_REMOTE_BEST2_URL = "REMOTE_BEST2_URL"
    private const val BEST_USER = "BEST_USER"
    private const val BEST_PASS = "BEST_PASS"
    private const val BEST2_USER = "BEST2_USER"
    private const val BEST2_PASS = "BEST2_PASS"

    fun initialize(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        // Limpar credenciais de teste antigas caso ainda existam no dispositivo
        if (prefs.getString(BEST2_USER, "") == "889248" && prefs.getString(BEST2_PASS, "") == "7772") {
            prefs.edit().remove(BEST2_USER).remove(BEST2_PASS).apply()
        }

        if (!prefs.getBoolean(KEY_INITIALIZED, false)) {
            val legacyUser = prefs.getString("SAVED_USER", "").orEmpty()
            val legacyPass = prefs.getString("SAVED_PASS", "").orEmpty()
            val legacyService = prefs.getString("SAVED_SERVICE", "").orEmpty()
            val migrateToBest2 = legacyService == BEST2
            if (legacyUser.isNotBlank() && legacyPass.isNotBlank() && legacyUser != "889248") {
                if (migrateToBest2) {
                    prefs.edit().putString(BEST2_USER, legacyUser).putString(BEST2_PASS, legacyPass).apply()
                } else {
                    prefs.edit().putString(BEST_USER, legacyUser).putString(BEST_PASS, legacyPass).apply()
                }
            }

            val initialService = if (migrateToBest2 && legacyUser.isNotBlank()) BEST2 else BEST
            prefs.edit()
                .putString(KEY_ACTIVE, prefs.getString(KEY_ACTIVE, initialService) ?: initialService)
                .putBoolean(KEY_INITIALIZED, true)
                .apply()
        }

        val active = activeServiceId(context)
        syncLegacyCredentials(context, active)
    }

    fun activeServiceId(context: Context): String {
        if (isStreamPlayDisabled(context)) {
            return BEST2
        }
        if (isTemplariosDisabled(context)) {
            return BEST
        }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_ACTIVE, BEST)?.takeIf { it == BEST2 } ?: BEST
    }

    fun baseUrl(context: Context, serviceId: String = activeServiceId(context)): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val hasCustomDefault = hasCustomDefaultBestUrl(context)
        val rawUrl = if (serviceId == BEST2) {
            prefs.getString(KEY_REMOTE_BEST2_URL, null)?.takeIf { it.isNotBlank() } ?: BEST2_URL
        } else {
            prefs.getString(KEY_REMOTE_BEST_URL, null)
                ?.takeIf { it.isNotBlank() && !(hasCustomDefault && it.equals(BEST_URL, ignoreCase = true)) }
                ?: defaultBestUrl(context)
        }
        return rawUrl.trim().trimEnd('/')
    }

    fun updateRemoteUrls(context: Context, bestUrl: String?, best2Url: String?) {
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        val hasCustomDefault = hasCustomDefaultBestUrl(context)
        if (!bestUrl.isNullOrBlank()) {
            val cleanBest = bestUrl.trim().trimEnd('/')
            if (hasCustomDefault && cleanBest.equals(BEST_URL, ignoreCase = true)) {
                editor.remove(KEY_REMOTE_BEST_URL)
            } else {
                editor.putString(KEY_REMOTE_BEST_URL, cleanBest)
            }
        }
        if (!best2Url.isNullOrBlank()) {
            editor.putString(KEY_REMOTE_BEST2_URL, best2Url.trim().trimEnd('/'))
        }
        editor.apply()
    }

    fun username(context: Context, serviceId: String = activeServiceId(context)): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val u = prefs.getString(if (serviceId == BEST2) BEST2_USER else BEST_USER, "").orEmpty()
        if (u.isNotBlank()) return u
        return prefs.getString("SAVED_USER", "").orEmpty()
    }

    fun password(context: Context, serviceId: String = activeServiceId(context)): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val p = prefs.getString(if (serviceId == BEST2) BEST2_PASS else BEST_PASS, "").orEmpty()
        if (p.isNotBlank()) return p
        return prefs.getString("SAVED_PASS", "").orEmpty()
    }

    fun select(context: Context, serviceId: String) {
        val validService = when {
            isStreamPlayDisabled(context) -> BEST2
            isTemplariosDisabled(context) -> BEST
            serviceId == BEST2 -> BEST2
            else -> BEST
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ACTIVE, validService)
            .putString("SAVED_SERVICE", validService)
            .apply()
        syncLegacyCredentials(context, validService)
    }

    fun saveCredentials(context: Context, serviceId: String, username: String, password: String) {
        val validService = if (serviceId == BEST2) BEST2 else BEST
        val userKey = if (validService == BEST2) BEST2_USER else BEST_USER
        val passKey = if (validService == BEST2) BEST2_PASS else BEST_PASS
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(userKey, username)
            .putString(passKey, password)
            .putString(KEY_ACTIVE, validService)
            .putString("SAVED_SERVICE", validService)
            .putString("SAVED_USER", username)
            .putString("SAVED_PASS", password)
            .remove("USER_LOGGED_OUT")
            .remove("LOGGED_OUT_USER")
            .apply()
    }

    fun clearAllCredentials(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(BEST_USER)
            .remove(BEST_PASS)
            .remove(BEST2_USER)
            .remove(BEST2_PASS)
            .remove("SAVED_USER")
            .remove("SAVED_PASS")
            .remove("AUTHENTICATED_DNS")
            .remove(KEY_REMOTE_BEST_URL)
            .putBoolean("auto_login", false)
            .apply()
    }

    private fun syncLegacyCredentials(context: Context, serviceId: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val username = username(context, serviceId)
        val password = password(context, serviceId)
        prefs.edit()
            .putString("SAVED_SERVICE", serviceId)
            .putString("SAVED_USER", username)
            .putString("SAVED_PASS", password)
            .apply()
    }
}
