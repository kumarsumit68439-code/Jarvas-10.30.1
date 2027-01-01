package com.jarvas.assistant.ai

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

@Suppress("DEPRECATION") // security-crypto is deprecated but still functional
class ApiKeyVault(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        context.applicationContext,
        "jarvas_vault",
        MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun save(c: ProviderConfig) {
        val p = c.provider.name
        prefs.edit()
            .putString("$p.url", c.baseUrl.trim())
            .putString("$p.key", c.apiKey.trim())
            .putString("$p.model", c.model.trim())
            .apply()
    }

    fun load(p: Provider) = ProviderConfig(
        p,
        // Preset URLs are fixed so a saved key cannot be redirected elsewhere
        if (p.editableUrl) prefs.getString("${p.name}.url", null) ?: p.baseUrl else p.baseUrl,
        prefs.getString("${p.name}.key", "").orEmpty(),
        prefs.getString("${p.name}.model", null) ?: p.models.firstOrNull().orEmpty()
    )

    fun activate(p: Provider?) = prefs.edit().putString("active", p?.name).apply()

    /** Non-null means Active Mode; null means Offline Mode. */
    fun active(): ProviderConfig? = prefs.getString("active", null)
        ?.let { load(Provider.valueOf(it)) }
        ?.takeIf { it.apiKey.isNotBlank() && it.model.isNotBlank() }

    fun delete(p: Provider) {
        if (prefs.getString("active", null) == p.name) activate(null)
        prefs.edit().remove("${p.name}.key").remove("${p.name}.url").remove("${p.name}.model").apply()
    }
}
