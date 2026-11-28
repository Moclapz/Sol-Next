/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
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
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Porcelain Dawn Orbit modal dialog presenting the author's WeChat QR code (with 1-tap Save to
 * Gallery via MediaStore — zero storage permissions on Android 10+) and RedNote (Xiaohongshu) ID.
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
        SolLanguage.ZH_CN -> "联系作者 · 扫码加微信"
        SolLanguage.ZH_TW -> "聯絡作者 · 掃碼加微信"
        SolLanguage.JA -> "作者に連絡 · WeChat QR"
        SolLanguage.KO -> "개발자 문의 · 위챗 QR"
        SolLanguage.AR -> "تواصل مع المؤلف · رمز WeChat"
        else -> "Contact Author · WeChat QR"
    }
    val subtitle = i18n.authorBadge
    val qrHint = when (lang) {
        SolLanguage.ZH_CN -> "微信扫一扫添加作者好友，反馈建议或技术交流"
        SolLanguage.ZH_TW -> "微信掃一掃新增作者好友，回饋建議或技術交流"
        SolLanguage.JA -> "WeChat でスキャンして作者へ直接ご連絡いただけます"
        SolLanguage.KO -> "위챗으로 QR 코드를 스캔해 개발자에게 문의하세요"
        SolLanguage.AR -> "امسح رمز QR عبر WeChat للتواصل مع المؤلف مباشرة"
        else -> "Scan with WeChat to contact the author directly for feedback & support"
    }
    val saveQrLabel = when (lang) {
        SolLanguage.ZH_CN -> "保存二维码到相册"
        SolLanguage.ZH_TW -> "儲存二維碼到相簿"
        SolLanguage.JA -> "QRを写真に保存"
        SolLanguage.KO -> "QR 코드 갤러리 저장"
        SolLanguage.AR -> "حفظ رمز QR في المعرض"
        else -> "Save QR to Gallery"
    }
    val savedToast = when (lang) {
        SolLanguage.ZH_CN -> "已保存作者微信二维码到相册（打开微信扫一扫选择相册即可）"
        SolLanguage.ZH_TW -> "已儲存作者微信二維碼到相簿"
        else -> "Author WeChat QR saved to Gallery"
    }
    val copyXhsLabel = if (isZh) "复制小红书号：871348474（映像河南）" else "Copy RedNote ID: 871348474"

    DawnDialog(
        title = title,
        subtitle = subtitle,
        onDismiss = onDismiss,
        dismissText = i18n.close,
        confirmText = saveQrLabel,
        onConfirm = {
            val ok = saveAuthorQrToGallery(context)
            runCatching {
                Toast.makeText(
                    context,
                    if (ok) savedToast else i18n.contactCopiedToast,
                    Toast.LENGTH_LONG,
                ).show()
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .testTag("sol-author-qr-dialog"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .widthIn(max = 260.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White)
                    .border(1.dp, DawnTokens.Silver, RoundedCornerShape(18.dp))
                    .padding(10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.sol_author_wechat_qr),
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(0.70f)
                        .clip(RoundedCornerShape(12.dp)),
                )
            }
            Text(
                text = qrHint,
                style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.sp),
                color = DawnTokens.Ink2,
                textAlign = TextAlign.Center,
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 42.dp)
                    .clip(SolShapes.Pill)
                    .background(DawnTokens.BlueSoft)
                    .dawnPressable(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("sol_author_xhs", "871348474"))
                            runCatching {
                                Toast.makeText(context, i18n.contactCopiedToast, Toast.LENGTH_SHORT).show()
                            }
                        },
                        pressedScale = 0.96f,
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = copyXhsLabel,
                    style = SolType.Micro.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                    color = DawnTokens.Blue,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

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
