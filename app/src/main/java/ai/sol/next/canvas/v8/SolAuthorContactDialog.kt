/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project (v9.5.0 Global & Domestic Author Contact Dialog)
 */

package ai.sol.next.canvas.v8

import ai.sol.next.R
import ai.sol.next.i18n.LocalSolLanguage
import ai.sol.next.i18n.LocalSolStrings
import ai.sol.next.i18n.SolLanguage
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Global & Domestic Author Contact Dialog:
 * - International channels (1-tap Email, GitHub Profile, GitHub Discussions, Official Website)
 * - China domestic channels (WeChat QR with 1-tap Save to Gallery + RedNote ID)
 */
@Composable
fun SolAuthorContactDialog(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val i18n = LocalSolStrings.current
    val lang = LocalSolLanguage.current
    val isZh = lang == SolLanguage.ZH_CN || lang == SolLanguage.ZH_TW

    val title = when (lang) {
        SolLanguage.ZH_CN -> "联系作者 · 全球与国内通道"
        SolLanguage.ZH_TW -> "聯絡作者 · 全球與國內通道"
        SolLanguage.JA -> "作者に連絡 · Global & WeChat"
        SolLanguage.KO -> "개발자 문의 · Global & WeChat"
        SolLanguage.AR -> "تواصل مع المؤلف · القنوات العالمية"
        else -> "Contact Author · Global & Direct"
    }
    val subtitle = if (isZh) "重阳 (Chongyang) · 欢迎全球用户反馈建议、Bug 或商务合作" else "Chongyang · Global feedback, bug reports & collaborations welcome"
    val saveQrLabel = when (lang) {
        SolLanguage.ZH_CN -> "保存微信二维码"
        SolLanguage.ZH_TW -> "儲存微信二維碼"
        SolLanguage.JA -> "WeChat QRを保存"
        SolLanguage.KO -> "WeChat QR 저장"
        else -> "Save WeChat QR"
    }
    val savedToast = if (isZh) "已保存作者微信二维码到相册" else "Author WeChat QR saved to Gallery"

    fun copyAndToast(label: String, text: String, msg: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        runCatching { Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
    }

    fun openExternal(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    DawnDialog(
        title = title,
        subtitle = subtitle,
        onDismiss = onDismiss,
        dismissText = i18n.close,
        confirmText = saveQrLabel,
        onConfirm = {
            val ok = saveAuthorQrToGallery(context)
            runCatching {
                Toast.makeText(context, if (ok) savedToast else i18n.contactCopiedToast, Toast.LENGTH_LONG).show()
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("sol-author-qr-dialog"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // International Contact Section (Email + GitHub + Global Discussions + Website)
            ContactPillRow(
                label = if (isZh) "国际邮箱：$AUTHOR_EMAIL" else "Email: $AUTHOR_EMAIL",
                actionLabel = if (isZh) "发邮件" else "Mail",
                onTapBody = {
                    copyAndToast("sol_email", AUTHOR_EMAIL, if (isZh) "已复制邮箱：$AUTHOR_EMAIL" else "Copied: $AUTHOR_EMAIL")
                },
                onTapAction = { openExternal("mailto:$AUTHOR_EMAIL?subject=Sol%20Next%20Feedback") },
            )
            ContactPillRow(
                label = "GitHub: @chongyangzhang92-hub",
                actionLabel = if (isZh) "打开" else "Open",
                onTapBody = {
                    copyAndToast("sol_gh", AUTHOR_GITHUB_URL, if (isZh) "已复制 GitHub 主页链接" else "Copied GitHub URL")
                },
                onTapAction = { openExternal(AUTHOR_GITHUB_URL) },
            )
            ContactPillRow(
                label = if (isZh) "全球社区讨论 (GitHub Discussions)" else "Global Community · GitHub Discussions",
                actionLabel = if (isZh) "进入" else "Join",
                onTapBody = { openExternal(AUTHOR_DISCUSSIONS_URL) },
                onTapAction = { openExternal(AUTHOR_DISCUSSIONS_URL) },
            )
            ContactPillRow(
                label = if (isZh) "官方网站：Sol Next Homepage" else "Website: Sol Next Official Site",
                actionLabel = if (isZh) "访问" else "Visit",
                onTapBody = { openExternal(AUTHOR_WEBSITE_URL) },
                onTapAction = { openExternal(AUTHOR_WEBSITE_URL) },
            )

            // China Domestic Channels (RedNote + WeChat QR)
            ContactPillRow(
                label = if (isZh) "小红书 (RedNote)：871348474" else "RedNote (Xiaohongshu): 871348474",
                actionLabel = if (isZh) "复制" else "Copy",
                onTapBody = { copyAndToast("sol_xhs", "871348474", i18n.contactCopiedToast) },
                onTapAction = { copyAndToast("sol_xhs", "871348474", i18n.contactCopiedToast) },
            )

            Box(
                Modifier
                    .widthIn(max = 210.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .border(1.dp, DawnTokens.Silver, RoundedCornerShape(16.dp))
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.sol_author_wechat_qr),
                    contentDescription = "WeChat QR",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.72f)
                        .clip(RoundedCornerShape(10.dp)),
                )
            }
            Text(
                text = if (isZh) "微信扫一扫也可直接联系作者，海外用户推荐使用国际邮箱或 GitHub Discussions"
                else "International users: reach out anytime via Email or GitHub Discussions. WeChat QR above is also available.",
                style = SolType.Micro.copy(fontSize = 11.5.sp, lineHeight = 16.sp),
                color = DawnTokens.Ink2,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ContactPillRow(
    label: String,
    actionLabel: String,
    onTapBody: () -> Unit,
    onTapAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(SolShapes.Pill)
            .background(DawnTokens.BlueSoft)
            .dawnPressable(onClick = onTapBody, pressedScale = 0.98f)
            .padding(start = 13.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
            color = DawnTokens.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .clip(SolShapes.Pill)
                .background(DawnTokens.Blue)
                .dawnPressable(onClick = onTapAction, pressedScale = 0.94f)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = actionLabel,
                style = SolType.Micro.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

const val AUTHOR_EMAIL = "chongyangzhang92@gmail.com"
const val AUTHOR_GITHUB_URL = "https://github.com/chongyangzhang92-hub"
const val AUTHOR_DISCUSSIONS_URL = "https://github.com/chongyangzhang92-hub/Sol-Next/discussions"
const val AUTHOR_WEBSITE_URL = "https://chongyangzhang92-hub.github.io/Sol-Next/"

private fun saveAuthorQrToGallery(context: Context): Boolean = runCatching {
    val bmp = BitmapFactory.decodeResource(context.resources, R.drawable.sol_author_wechat_qr) ?: return@runCatching false
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "SolNext_Author_WeChat_QR.jpg")
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/SolNext")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
    try {
        resolver.openOutputStream(uri)?.use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 96, out)
        } ?: return@runCatching false
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        true
    } catch (_: Throwable) {
        resolver.delete(uri, null, null)
        false
    } finally {
        bmp.recycle()
    }
}.getOrDefault(false)
