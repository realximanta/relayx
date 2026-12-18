package com.relayx.app.links.safebrowser

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast

/** User-initiated outbound links only. No incoming intent handler, WebView, browser script
 * bridge, referrer/header/token injection, warm-up/network request, or local browsing history.
 * The browser controls its cookies, navigation and redirects after launch. */
internal object SafeLinks {
    private const val SESSION = "android.support.customtabs.extra.SESSION"
    private const val CUSTOM_TABS = "android.support.customtabs.action.CustomTabsService"
    private data class Browser(val pkg: String, val label: String)

    fun label(raw: String): String? = LinkPolicy.parse(raw)?.let { it.publicUsername?.let { name -> "@$name" } ?: it.origin }

    /** Optional lookup callback receives only a validated handle. A parent can perform an
     * account-scoped SearchPublicChat on explicit selection. It must not auto-join/send/start. */
    fun show(context: Context, raw: String, onPublicChat: ((String) -> Unit)? = null, onOpened: () -> Unit = {}) {
        val target = LinkPolicy.parse(raw)
        if (target == null) {
            toast(context, "Unsupported or unsafe destination."); return
        }
        val builder = AlertDialog.Builder(context).setTitle("Open " + target.origin + "?")
            .setMessage(buildString {
                if (!target.secure) append("HTTP is not encrypted.\n\n")
                append(target.url)
                append("\n\nThe browser receives this address and may use its own signed-in cookies. RelayX does not send your Telegram session.")
            })
            .setPositiveButton("Browser tab") { _, _ -> chooseBrowser(context, target, true, onOpened) }
            .setNeutralButton("External browser") { _, _ -> chooseBrowser(context, target, false, onOpened) }
        if (target.publicUsername != null && onPublicChat != null) {
            builder.setNegativeButton("View @${target.publicUsername}") { _, _ -> onPublicChat(target.publicUsername) }
        } else builder.setNegativeButton("Cancel", null)
        val dialog = builder.create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
    }

    @Suppress("DEPRECATION")
    private fun chooseBrowser(context: Context, target: LinkPolicy.Destination, tab: Boolean, onOpened: () -> Unit) {
        val pm = context.packageManager
        // Only packages which can handle generic web destinations. Do not hand the real URL
        // to random deep-link handlers or guess a vendor. No device-wide package visibility.
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/")).addCategory(Intent.CATEGORY_BROWSABLE)
        val preferred = pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        val browsers = pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY or PackageManager.GET_RESOLVED_FILTER).asSequence()
            .filter { match -> match.activityInfo.exported && match.filter?.let { f ->
                f.hasAction(Intent.ACTION_VIEW) && f.hasCategory(Intent.CATEGORY_BROWSABLE) &&
                    f.hasDataScheme("https") && f.countDataAuthorities() == 0 && f.countDataPaths() == 0 &&
                    f.countDataSchemeSpecificParts() == 0
            } == true }
            .map { Browser(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .distinctBy { it.pkg }
            .filter { !tab || pm.resolveService(Intent(CUSTOM_TABS).setPackage(it.pkg), 0)?.serviceInfo?.exported == true }
            .sortedBy { it.label.lowercase() }.toList()
        fun launch(browser: Browser) {
            val view = browserIntent(target, browser.pkg, tab)
            try { context.startActivity(view) }
            catch (_: ActivityNotFoundException) { toast(context, "Browser unavailable. Choose another browser."); return }
            catch (_: SecurityException) { toast(context, "Android did not allow this link to open."); return }
            onOpened()
        }
        if (browsers.isEmpty()) {
            if (tab) {
                AlertDialog.Builder(context).setTitle("Browser tabs unavailable")
                    .setMessage("Open this address in a full browser instead?")
                    .setPositiveButton("Choose browser") { _, _ -> chooseBrowser(context, target, false, onOpened) }
                    .setNegativeButton("Cancel", null).show()
            } else toast(context, "No compatible web browser is available.")
            return
        }
        val selected = browsers.find { it.pkg == preferred } ?: browsers.singleOrNull()
        if (selected != null) { launch(selected); return }
        AlertDialog.Builder(context).setTitle(if (tab) "Choose a tab provider" else "Choose a browser")
            .setItems(browsers.map { "${it.label} (${it.pkg})" }.toTypedArray()) { _, i -> launch(browsers[i]) }
            .setNegativeButton("Cancel", null).show()
    }
    // A null Custom Tabs session binder asks for a non-prewarmed tab. Only recipient
    // packages discovered as browsers above enter this function, never a package in a URL.
    internal fun browserIntent(target: LinkPolicy.Destination, pkg: String, tab: Boolean): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(target.url)).addCategory(Intent.CATEGORY_BROWSABLE)
            .setPackage(pkg).apply {
                if (tab) putExtras(Bundle().apply { putBinder(SESSION, null) })
            }

    private fun toast(context: Context, text: String) { Toast.makeText(context, text, Toast.LENGTH_LONG).show() }
}
