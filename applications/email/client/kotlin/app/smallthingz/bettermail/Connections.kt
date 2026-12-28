package app.smallthingz.bettermail

import androidx.lifecycle.lifecycleScope
import app.smallthingz.bettermail.mcp.McpConnections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ConnectionRow(val title: String, val detail: String, val action: (() -> Unit)? = null)

private fun String.permissionLabel() = when (this) {
    "accounts.list" -> "Accounts"
    "folders.list" -> "Folders"
    "messages.search" -> "Search mail"
    "messages.read" -> "Read mail"
    "attachments.read" -> "Attachments"
    "settings.get" -> "Display settings"
    "navigation.open" -> "Open messages"
    "drafts.create" -> "Drafts"
    "accounts.sync" -> "Sync"
    else -> this
}

internal fun MainActivity.connections() {
    model.route = "connections"
    lifecycleScope.launch {
        val result = withContext(Dispatchers.IO) {
            runCatching { McpConnections.grants(applicationContext).sortedBy { it.packageName.lowercase() } }
        }
        if (isFinishing || isDestroyed || model.route != "connections") return@launch
        val grants = result.getOrElse {
            settingsPage(connectionRows = listOf(ConnectionRow("Could not load connections", "Try again") { connections() }))
            return@launch
        }
        if (grants.isEmpty()) {
            settingsPage(connectionRows = listOf(ConnectionRow("No connections", "Request a connection from your agent app.")))
            return@launch
        }
        settingsPage(connectionRows = grants.map { grant ->
            val label = runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(grant.packageName, 0)).toString()
            }.getOrDefault(grant.packageName)
            val detail = (listOf(grant.packageName).filter { it != label } + grant.accounts +
                grant.tools.map { it.permissionLabel() }.joinToString(", ")).joinToString("\n")
            ConnectionRow(label, detail) {
                MailSheet(this@connections)
                    .setTitle("Revoke access?")
                    .setMessage("$label will lose its approved BetterMail access.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Revoke") { _, _ ->
                        lifecycleScope.launch {
                            val revoked = withContext(Dispatchers.IO) { McpConnections.revoke(applicationContext, grant) }
                            if (!revoked) notice("Could not revoke this connection.")
                            if (model.route == "connections") connections()
                        }
                    }.show()
            }
        })
    }
}
