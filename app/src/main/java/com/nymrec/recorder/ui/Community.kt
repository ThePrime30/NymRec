package com.nymrec.recorder.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Community and contact links, shown in Settings › Community & contact. */
object Community {
    const val TELEGRAM = "https://t.me/NymBrows"
    const val INSTAGRAM = "https://www.instagram.com/_vexo69/"
    const val X = "https://x.com/xos71"
    const val EMAIL = "xos71@hotmail.com"

    enum class Kind { Web, Email }

    data class Link(val icon: ImageVector, val title: String, val subtitle: String, val target: String, val kind: Kind = Kind.Web)

    val links = listOf(
        Link(Icons.AutoMirrored.Rounded.Send, "Feedback & support", "Telegram · t.me/NymBrows", TELEGRAM),
        Link(Icons.Rounded.PhotoCamera, "Instagram", "@_vexo69", INSTAGRAM),
        Link(Icons.Rounded.AlternateEmail, "X", "@xos71", X),
        Link(Icons.Rounded.Email, "Email", EMAIL, EMAIL, Kind.Email),
    )

    /**
     * Opens [link] with ACTION_VIEW (web) or ACTION_SENDTO (mailto:). When no app can handle it, the address is
     * copied to the clipboard and a short message explains what happened, instead of crashing.
     */
    fun open(ctx: Context, link: Link) {
        val intent = when (link.kind) {
            Kind.Web -> Intent(Intent.ACTION_VIEW, Uri.parse(link.target))
            Kind.Email -> Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${link.target}")).apply {
                putExtra(Intent.EXTRA_EMAIL, arrayOf(link.target))
                putExtra(Intent.EXTRA_SUBJECT, "NymRec feedback")
            }
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = try {
            ctx.startActivity(intent); true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
        if (opened) return
        val copied = runCatching {
            ctx.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText(link.title, link.target)) != null
        }.getOrDefault(false)
        val what = if (link.kind == Kind.Email) "email app" else "app"
        val msg = if (copied) "No $what found to open this. ${link.target} was copied to the clipboard."
        else "No $what found to open ${link.target}."
        // Android 13+ shows its own clipboard confirmation; still show ours so the reason is clear.
        Toast.makeText(ctx, msg, if (Build.VERSION.SDK_INT >= 33) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
    }
}

@Composable
fun CommunityLinks(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    Column(modifier) {
        Community.links.forEach { link ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .clickable(onClickLabel = "Open ${link.title}") { Community.open(ctx, link) }
                    .padding(vertical = 10.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(32.dp).clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(link.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(link.title, style = MaterialTheme.typography.bodyLarge)
                    Text(link.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
fun CommunityCard() {
    GlassCard {
        SectionHeader(Icons.Rounded.Forum, "Community & contact", "Questions, bug reports and ideas are welcome")
        CommunityLinks()
    }
}
