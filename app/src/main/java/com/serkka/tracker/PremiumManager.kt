package com.serkka.tracker

import android.accounts.AccountManager
import android.content.Context
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.firebase.remoteconfig.FirebaseRemoteConfig
import com.google.firebase.remoteconfig.remoteConfigSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Premium (weekly Google Drive backups). Overclock isn't on Google Play, so there's no in-app
 * purchase: people pay once with PayPal ([PAYPAL_URL], [MIN_PRICE] or more) and write their
 * Google account in the payment note, then the developer adds that account's hash to the
 * `premium_email_hashes` list in Firebase Remote Config. The app compares the hashes of the
 * Google accounts it can see with that list, on the phone.
 */
class PremiumManager private constructor(context: Context) {

    companion object {
        const val PAYPAL_URL = "https://paypal.me/SeveriTuominen"
        const val MIN_PRICE = "€2"

        // Remote Config values are readable by anyone holding the APK (its Firebase API key
        // fetches the whole template), so the list holds salted SHA-256 hashes, never
        // addresses. Comma/space separated, 64 lowercase hex chars each. Generate one with
        // premiumEmailHash("someone@example.com") or tools/premium_hash.py.
        private const val RC_KEY_PREMIUM_EMAIL_HASHES = "premium_email_hashes"
        private const val PREMIUM_HASH_SALT = "overclock-premium:"

        /** Salted SHA-256 (hex) of a normalised email — the value to put in Remote Config. */
        fun premiumEmailHash(email: String): String =
            java.security.MessageDigest.getInstance("SHA-256")
                .digest((PREMIUM_HASH_SALT + email.trim().lowercase()).toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        @Volatile
        private var instance: PremiumManager? = null

        fun getInstance(context: Context): PremiumManager {
            return instance ?: synchronized(this) {
                instance ?: PremiumManager(context.applicationContext).also { instance = it }
            }
        }
    }

    private val appContext = context.applicationContext
    private val remoteConfig = FirebaseRemoteConfig.getInstance().apply {
        setConfigSettingsAsync(remoteConfigSettings { minimumFetchIntervalInSeconds = 1800 })
        setDefaultsAsync(mapOf(RC_KEY_PREMIUM_EMAIL_HASHES to ""))
    }

    private val _isPremium = MutableStateFlow(false)
    val isPremium: StateFlow<Boolean> = _isPremium

    init {
        fetch()
    }

    private fun getPremiumEmailHashes(): Set<String> {
        return remoteConfig.getString(RC_KEY_PREMIUM_EMAIL_HASHES)
            .split(',', ' ', '\n')
            .map { it.trim().lowercase() }
            .filter { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
            .toSet()
    }

    /**
     * The Google accounts the app can see: the phone's accounts that are visible to it, plus the
     * account signed in to Overclock (Settings → Premium → Already paid?). Android 8+ only shows
     * an app the accounts it has been given, so the sign-in is what makes a buyer's account count.
     */
    @Suppress("DEPRECATION") // GoogleSignIn: the same (deprecated) sign-in the rest of the app uses
    private fun googleEmails(): Set<String> {
        val emails = mutableSetOf<String>()
        try {
            AccountManager.get(appContext).getAccountsByType("com.google").forEach { emails += it.name }
        } catch (_: Exception) { }
        try {
            GoogleSignIn.getLastSignedInAccount(appContext)?.email?.let { emails += it }
        } catch (_: Exception) { }
        return emails
    }

    private fun checkList(): Boolean {
        val hashes = getPremiumEmailHashes()
        if (hashes.isEmpty()) return false
        return googleEmails().any { premiumEmailHash(it) in hashes }
    }

    /**
     * Fetch the list and re-evaluate. Normally Remote Config serves a cached copy for up to
     * 30 min, but [forceFresh] (manual check) — or a cached copy that has no hash list at all,
     * e.g. one fetched before `premium_email_hashes` existed — bypasses the cache.
     */
    private fun fetch(forceFresh: Boolean = false, onDone: ((Boolean) -> Unit)? = null) {
        // ensureInitialized: the cached (activated) config loads from disk asynchronously, so
        // wait for it before deciding whether it's missing the hash list.
        remoteConfig.ensureInitialized().continueWithTask {
            val needsFresh = forceFresh || getPremiumEmailHashes().isEmpty()
            if (needsFresh) remoteConfig.fetch(0) else remoteConfig.fetch()
        }.continueWithTask { remoteConfig.activate() }.addOnCompleteListener {
            val premium = checkList()
            _isPremium.value = premium
            onDone?.invoke(premium)
        }
    }

    /** On app start/resume: uses the cached list when it's fresh enough. */
    fun refresh() = fetch()

    /** Manual check after signing in: always fetches the list fresh. */
    fun checkNow(onDone: (Boolean) -> Unit) = fetch(forceFresh = true, onDone = onDone)
}
