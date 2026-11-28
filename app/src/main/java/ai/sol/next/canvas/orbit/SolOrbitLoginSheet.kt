/*
 * Copyright (c) 2026 重阳 (Chongyang) — Sol Next Project
 * Licensed under the Apache License, Version 2.0.
 */

package ai.sol.next.canvas.orbit

import ai.sol.next.auth.SolAccountAuthManager
import ai.sol.next.auth.SolAccountAuthManager.PasswordStrength
import ai.sol.next.canvas.v8.SolOrbitLogoMark
import ai.sol.next.ui.theme.SolShapes
import ai.sol.next.ui.theme.SolType
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Shared 2-step Native Material 3 Setup Progress Header (`① 登录账号` ─── `② 开启权限`).
 */
@Composable
internal fun OrbitOnboardingStepHeader(
    palette: OrbitPalette,
    activeStep: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        StepBadgePill(
            palette = palette,
            stepNumber = 1,
            label = "登录账号",
            completed = activeStep > 1,
            active = activeStep == 1,
        )
        Box(
            modifier = Modifier
                .width(34.dp)
                .height(2.dp)
                .padding(horizontal = 6.dp)
                .background(if (activeStep > 1) palette.green else palette.border),
        )
        StepBadgePill(
            palette = palette,
            stepNumber = 2,
            label = "开启权限",
            completed = activeStep > 2,
            active = activeStep == 2,
        )
    }
}

@Composable
private fun StepBadgePill(
    palette: OrbitPalette,
    stepNumber: Int,
    label: String,
    completed: Boolean,
    active: Boolean,
) {
    val bg = when {
        completed -> palette.greenSoft
        active -> palette.blueContainer
        else -> palette.surface
    }
    val fg = when {
        completed -> palette.green
        active -> palette.onBlueContainer
        else -> palette.ink3
    }
    Row(
        modifier = Modifier
            .clip(SolShapes.Pill)
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (completed) {
            OrbitIcon(OrbitIconKind.CHECK, palette.green, 13.dp)
        } else {
            Text(
                text = "$stepNumber",
                style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
                color = fg,
            )
        }
        Text(
            text = label,
            style = SolType.Micro.copy(
                fontSize = 12.5.sp,
                fontWeight = if (active || completed) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = fg,
        )
    }
}

/**
 * Full-Screen Native Material 3 Mandatory Login & Registration Gate (Stage 1 of 2: Login -> Permissions -> Workspace).
 * Real cloud password authentication + native Google Sign-In; unlocks built-in DeepSeek V4.1 Flash upon sign-in.
 */
@Composable
fun SolOrbitLoginGateScreen(
    isDark: Boolean,
    authManager: SolAccountAuthManager,
    onRequestGooglePicker: (onFallbackToManual: () -> Unit) -> Unit,
    onSignedInToast: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = rememberOrbitPalette(isDark)
    var googleFallbackNotice by remember { mutableStateOf<String?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg)
            .testTag("sol-orbit-login-gate"),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.55f to palette.chatBottomGlow.copy(alpha = if (palette.isDark) 0.28f else 0.36f),
                        1.0f to palette.chatBottomGlow.copy(alpha = if (palette.isDark) 0.52f else 0.68f),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OrbitOnboardingStepHeader(palette = palette, activeStep = 1)
            Spacer(Modifier.height(2.dp))
            SolOrbitLogoMark(size = 52.dp)

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "欢迎使用 Sol Next",
                    style = SolType.Title.copy(fontSize = 24.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.3).sp),
                    color = palette.ink,
                )
                Text(
                    text = "登录或注册 Sol Next 账号，下一步完成基础权限即可开始体验",
                    style = SolType.Body.copy(fontSize = 13.5.sp, lineHeight = 19.sp),
                    color = palette.ink2,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }

            DeepseekEntitlementBanner(palette = palette)

            OrbitPasswordAuthForm(
                palette = palette,
                authManager = authManager,
                externalNotice = googleFallbackNotice,
                onClearExternalNotice = { googleFallbackNotice = null },
                onRequestGooglePicker = {
                    googleFallbackNotice = null
                    onRequestGooglePicker {
                        googleFallbackNotice = "当前设备未登录系统 Google 账号，请使用上方手机号或邮箱注册/登录"
                    }
                },
                onSignedIn = { msg -> onSignedInToast(msg) },
            )

            Spacer(Modifier.height(2.dp))
            Text(
                text = "密码经 PBKDF2-SHA256 安全哈希校验 · 本机会话由 Android Keystore AES-256-GCM 硬件加密",
                style = SolType.Micro.copy(fontSize = 11.sp),
                color = palette.ink3,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Native Material 3 Account Center & Login Bottom Sheet:
 * - Signed out: `账号登录` | `注册新账号` + Google system picker + Terms & Privacy modal reader.
 * - Signed in: Full Account Center with `✓ 免费内置 DeepSeek 已激活`, Edit Nickname, Change Password,
 *   Model/App Settings shortcuts, Sign Out, and compliant Delete Account with password verification.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OrbitLoginBottomSheet(
    palette: OrbitPalette,
    authManager: SolAccountAuthManager,
    currentAccount: SolAccountAuthManager.SolUserAccount?,
    onDismiss: () -> Unit,
    onRequestGooglePicker: (onFallbackToManual: () -> Unit) -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenModelSettings: () -> Unit = {},
    onSignedInToast: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var googleFallbackNotice by remember { mutableStateOf<String?>(null) }
    var editNameOpen by remember { mutableStateOf(false) }
    var changePasswordOpen by remember { mutableStateOf(false) }
    var deleteAccountOpen by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = if (palette.isDark) palette.surface else Color.White,
        contentColor = palette.ink,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 22.dp, end = 22.dp, bottom = 22.dp)
                .testTag("orbit-login-sheet"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SolOrbitLogoMark(size = 44.dp)

            if (currentAccount != null) {
                Text(
                    text = "Sol Next 账号中心",
                    style = SolType.Title.copy(fontSize = 19.sp, fontWeight = FontWeight.Medium),
                    color = palette.ink,
                )

                // Account Summary Card + Built-in DeepSeek Active Badge
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = if (palette.isDark) palette.surfaceHigh else palette.surface,
                    border = BorderStroke(0.8.dp, palette.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(providerAccent(currentAccount.provider)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = currentAccount.avatarInitial.take(2),
                                    style = SolType.BodyStrong.copy(fontSize = 17.sp),
                                    color = Color.White,
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = currentAccount.displayName,
                                        style = SolType.BodyStrong.copy(fontSize = 16.sp),
                                        color = palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    Text(
                                        text = currentAccount.provider.label,
                                        style = SolType.Micro.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                        color = palette.onBlueContainer,
                                        modifier = Modifier
                                            .clip(SolShapes.Pill)
                                            .background(palette.blueContainer)
                                            .padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                                Text(
                                    text = currentAccount.email
                                        .ifBlank { currentAccount.phoneMasked }
                                        .ifBlank { "UID: ${currentAccount.uid}" },
                                    style = SolType.Micro.copy(fontSize = 12.5.sp),
                                    color = palette.ink2,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // Green Entitlement Pill: ✓ 免费内置 DeepSeek 已激活
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.greenSoft,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("orbit-account-deepseek-active"),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OrbitIcon(OrbitIconKind.CHECK, palette.green, 14.dp)
                                Text(
                                    text = "✓ 免费内置 DeepSeek 已激活 · 对话与任务免配 API Key",
                                    style = SolType.Micro.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                    color = palette.green,
                                )
                            }
                        }
                    }
                }

                // Profile & Security Management Row: 修改昵称 | 修改密码
                val isPasswordAccount = currentAccount.provider == SolAccountAuthManager.AuthProvider.PHONE ||
                    currentAccount.provider == SolAccountAuthManager.AuthProvider.EMAIL
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AccountActionOutlinePill(
                        palette = palette,
                        label = "修改昵称",
                        onClick = { editNameOpen = true },
                        modifier = Modifier.weight(1f).testTag("orbit-account-edit-name"),
                    )
                    if (isPasswordAccount) {
                        AccountActionOutlinePill(
                            palette = palette,
                            label = "修改密码",
                            onClick = { changePasswordOpen = true },
                            modifier = Modifier.weight(1f).testTag("orbit-account-change-password"),
                        )
                    }
                }

                // Settings Shortcuts Row
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AccountActionOutlinePill(
                        palette = palette,
                        label = "模型与订阅 ›",
                        onClick = { onDismiss(); onOpenModelSettings() },
                        modifier = Modifier.weight(1f),
                    )
                    AccountActionOutlinePill(
                        palette = palette,
                        label = "应用设置 ›",
                        onClick = { onDismiss(); onOpenSettings() },
                        modifier = Modifier.weight(1f),
                    )
                }

                // Primary Actions Row: 退出登录 | 完成
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        onClick = {
                            authManager.signOut()
                            onDismiss()
                            onSignedInToast("已安全退出登录")
                        },
                        shape = SolShapes.Pill,
                        color = palette.redSoft,
                        modifier = Modifier.weight(1f).testTag("orbit-account-sign-out"),
                    ) {
                        Text(
                            text = "退出登录",
                            style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                            color = palette.red,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 13.dp),
                        )
                    }
                    Surface(
                        onClick = onDismiss,
                        shape = SolShapes.Pill,
                        color = palette.blue,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = "完成",
                            style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                            color = palette.onBlue,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 13.dp),
                        )
                    }
                }

                TextButton(
                    onClick = { deleteAccountOpen = true },
                    modifier = Modifier.testTag("orbit-account-delete"),
                ) {
                    Text(
                        text = "永久注销此账号",
                        style = SolType.Micro.copy(fontSize = 12.sp),
                        color = palette.ink3,
                    )
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "登录或注册 Sol Next",
                        style = SolType.Title.copy(fontSize = 20.sp, fontWeight = FontWeight.Medium),
                        color = palette.ink,
                    )
                    Text(
                        text = "支持手机验证码、邮箱密码及微信 / QQ / 飞书 / Google 登录",
                        style = SolType.Micro.copy(fontSize = 12.5.sp),
                        color = palette.ink2,
                        textAlign = TextAlign.Center,
                    )
                }

                DeepseekEntitlementBanner(palette = palette)

                OrbitPasswordAuthForm(
                    palette = palette,
                    authManager = authManager,
                    externalNotice = googleFallbackNotice,
                    onClearExternalNotice = { googleFallbackNotice = null },
                    onRequestGooglePicker = {
                        googleFallbackNotice = null
                        onRequestGooglePicker {
                            googleFallbackNotice = "当前设备未登录系统 Google 账号，请使用上方手机号或邮箱注册/登录"
                        }
                    },
                    onSignedIn = { msg ->
                        onSignedInToast(msg)
                        onDismiss()
                    },
                )
            }
        }
    }

    if (editNameOpen && currentAccount != null) {
        EditDisplayNameDialog(
            palette = palette,
            authManager = authManager,
            initialName = currentAccount.displayName,
            onDismiss = { editNameOpen = false },
            onUpdated = { msg ->
                editNameOpen = false
                onSignedInToast(msg)
            },
        )
    }

    if (changePasswordOpen && currentAccount != null) {
        ChangePasswordDialog(
            palette = palette,
            authManager = authManager,
            onDismiss = { changePasswordOpen = false },
            onChanged = { msg ->
                changePasswordOpen = false
                onSignedInToast(msg)
            },
        )
    }

    if (deleteAccountOpen && currentAccount != null) {
        DeleteAccountConfirmDialog(
            palette = palette,
            authManager = authManager,
            requirePassword = currentAccount.provider == SolAccountAuthManager.AuthProvider.PHONE ||
                currentAccount.provider == SolAccountAuthManager.AuthProvider.EMAIL,
            onDismiss = { deleteAccountOpen = false },
            onDeleted = { msg ->
                deleteAccountOpen = false
                onDismiss()
                onSignedInToast(msg)
            },
        )
    }
}

@Composable
private fun AccountActionOutlinePill(
    palette: OrbitPalette,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = SolShapes.Pill,
        color = if (palette.isDark) palette.surface else Color.White,
        border = BorderStroke(0.8.dp, palette.border),
        modifier = modifier,
    ) {
        Text(
            text = label,
            style = SolType.Micro.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
            color = palette.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 10.dp),
        )
    }
}

@Composable
private fun DeepseekEntitlementBanner(palette: OrbitPalette) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = palette.blueContainer.copy(alpha = if (palette.isDark) 0.55f else 0.72f),
        border = BorderStroke(0.8.dp, palette.blue.copy(alpha = 0.25f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("orbit-login-deepseek-banner"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OrbitIcon(OrbitIconKind.CHECK, palette.onBlueContainer, 15.dp)
            Text(
                text = "正常登录即免费畅享内置 DeepSeek V4.1 Flash · 无需配置 API Key",
                style = SolType.Micro.copy(fontSize = 12.2.sp, fontWeight = FontWeight.SemiBold, lineHeight = 17.sp),
                color = palette.onBlueContainer,
            )
        }
    }
}

private enum class AuthFormTab { OTP, PASSWORD_LOGIN, REGISTER }

@Composable
private fun OrbitPasswordAuthForm(
    palette: OrbitPalette,
    authManager: SolAccountAuthManager,
    externalNotice: String?,
    onClearExternalNotice: () -> Unit,
    onRequestGooglePicker: () -> Unit,
    onSignedIn: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    var activeTab by remember { mutableStateOf(AuthFormTab.OTP) }
    var countryCode by remember { mutableStateOf("+86") }
    var ccMenuOpen by remember { mutableStateOf(false) }
    var identifier by remember { mutableStateOf("") }
    var otpCode by remember { mutableStateOf("") }
    var otpCooldownSec by remember { mutableIntStateOf(0) }
    var sendingCode by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var confirmVisible by remember { mutableStateOf(false) }
    var agreedLegal by remember { mutableStateOf(true) }
    var legalDocDialog by remember { mutableStateOf<LegalDocKind?>(null) }
    var busy by remember { mutableStateOf(false) }
    var oauthBusyProvider by remember { mutableStateOf<SolAccountAuthManager.AuthProvider?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    LaunchedEffect(otpCooldownSec) {
        if (otpCooldownSec > 0) {
            delay(1_000L)
            otpCooldownSec = (otpCooldownSec - 1).coerceAtLeast(0)
        }
    }

    val isRegisterMode = activeTab == AuthFormTab.REGISTER
    val isOtpMode = activeTab == AuthFormTab.OTP
    val looksLikeEmailOrIntl = identifier.contains('@') ||
        identifier.any { it.isLetter() } ||
        identifier.trimStart().startsWith('+')
    val strength = remember(password) { SolAccountAuthManager.evaluatePasswordStrength(password) }
    val confirmMismatch = isRegisterMode && confirmPassword.isNotEmpty() && password != confirmPassword

    fun triggerRequestCode() {
        if (busy || sendingCode || otpCooldownSec > 0) return
        keyboard?.hide()
        onClearExternalNotice()
        if (!agreedLegal) {
            isError = true
            statusMessage = "请先阅读并勾选同意《用户服务协议》与《隐私政策》"
            return
        }
        scope.launch {
            sendingCode = true
            statusMessage = null
            val res = authManager.requestVerificationCode(identifier, countryCode)
            sendingCode = false
            isError = !res.ok
            statusMessage = res.message
            if (res.cooldownSeconds > 0 && (res.ok || res.statusCode == 429)) {
                otpCooldownSec = res.cooldownSeconds
            }
        }
    }

    fun submitAuth() {
        if (busy) return
        keyboard?.hide()
        onClearExternalNotice()
        if (!agreedLegal) {
            isError = true
            statusMessage = "请先阅读并勾选同意《用户服务协议》与《隐私政策》"
            return
        }
        scope.launch {
            busy = true
            statusMessage = null
            val res = when (activeTab) {
                AuthFormTab.OTP -> authManager.signInWithVerificationCode(
                    identifier = identifier,
                    verificationCode = otpCode,
                    displayName = displayName,
                    countryCode = countryCode,
                )
                AuthFormTab.REGISTER -> authManager.registerWithPassword(
                    identifier = identifier,
                    password = password,
                    confirmPassword = confirmPassword,
                    displayName = displayName,
                    countryCode = countryCode,
                )
                AuthFormTab.PASSWORD_LOGIN -> authManager.loginWithPassword(
                    identifier = identifier,
                    password = password,
                    countryCode = countryCode,
                )
            }
            busy = false
            isError = !res.ok
            statusMessage = res.message
            if (res.ok) {
                onSignedIn(res.message)
            }
        }
    }

    fun triggerThirdPartyOAuth(provider: SolAccountAuthManager.AuthProvider) {
        if (busy || oauthBusyProvider != null) return
        keyboard?.hide()
        onClearExternalNotice()
        if (!agreedLegal) {
            isError = true
            statusMessage = "请先阅读并勾选同意《用户服务协议》与《隐私政策》"
            return
        }
        if (provider == SolAccountAuthManager.AuthProvider.GOOGLE) {
            onRequestGooglePicker()
            return
        }
        scope.launch {
            oauthBusyProvider = provider
            statusMessage = null
            val res = authManager.startSocialOAuth(context, provider)
            oauthBusyProvider = null
            isError = !res.ok
            statusMessage = res.message
        }
    }

    // 1. Mature 3-Tab Auth Mode Selector: `验证码登录` | `密码登录` | `注册账号`
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SolShapes.Pill)
            .background(palette.surface)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        listOf(
            Triple(AuthFormTab.OTP, "验证码登录", "orbit-auth-tab-otp"),
            Triple(AuthFormTab.PASSWORD_LOGIN, "密码登录", "orbit-auth-tab-login"),
            Triple(AuthFormTab.REGISTER, "注册账号", "orbit-auth-tab-register"),
        ).forEach { (tab, label, tag) ->
            val selected = activeTab == tab
            Surface(
                onClick = {
                    if (!busy) {
                        activeTab = tab
                        statusMessage = null
                        onClearExternalNotice()
                    }
                },
                shape = SolShapes.Pill,
                color = if (selected) (if (palette.isDark) palette.surfaceHigh else Color.White) else Color.Transparent,
                shadowElevation = if (selected && !palette.isDark) 2.dp else 0.dp,
                modifier = Modifier
                    .weight(1f)
                    .testTag(tag),
            ) {
                Text(
                    text = label,
                    style = SolType.Micro.copy(
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = if (selected) palette.ink else palette.ink2,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }

    // 2. Unified Phone / Email Input Row (auto-adapts country code pill when entering digits)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!looksLikeEmailOrIntl) {
            Box {
                Surface(
                    onClick = { if (!busy) ccMenuOpen = true },
                    shape = RoundedCornerShape(14.dp),
                    color = if (palette.isDark) palette.surface else Color.White,
                    border = BorderStroke(0.8.dp, palette.border),
                    modifier = Modifier.height(56.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = countryCode,
                            style = SolType.BodyStrong.copy(fontSize = 14.5.sp),
                            color = palette.ink,
                        )
                        OrbitIcon(OrbitIconKind.CHEVRON_DOWN, palette.ink2, 12.dp)
                    }
                }
                DropdownMenu(
                    expanded = ccMenuOpen,
                    onDismissRequest = { ccMenuOpen = false },
                    containerColor = if (palette.isDark) palette.surfaceHigh else Color.White,
                ) {
                    SolAccountAuthManager.COUNTRY_CODES.forEach { (cc, region) ->
                        DropdownMenuItem(
                            text = { Text("$cc  $region", fontSize = 14.sp, color = palette.ink) },
                            onClick = {
                                countryCode = cc
                                ccMenuOpen = false
                            },
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = identifier,
            onValueChange = { raw ->
                identifier = raw.take(120)
                statusMessage = null
                onClearExternalNotice()
            },
            label = { Text(if (isOtpMode) "手机号或邮箱" else "手机号或邮箱") },
            placeholder = { Text("输入 11 位手机号或邮箱地址") },
            singleLine = true,
            enabled = !busy,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next,
            ),
            keyboardActions = KeyboardActions(
                onNext = { focusManager.moveFocus(FocusDirection.Down) },
            ),
            colors = orbitLoginFieldColors(palette),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .weight(1f)
                .testTag("orbit-login-identifier-input"),
        )
    }

    // 3a. Verification Code Row (when in `验证码登录` tab)
    if (isOtpMode) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = otpCode,
                onValueChange = { raw ->
                    otpCode = raw.filter { it.isDigit() }.take(6)
                    statusMessage = null
                    onClearExternalNotice()
                },
                label = { Text("6 位短信 / 邮箱验证码") },
                placeholder = { Text("输入 6 位数字") },
                singleLine = true,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { submitAuth() },
                ),
                colors = orbitLoginFieldColors(palette),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("orbit-login-otp-input"),
            )

            Surface(
                onClick = ::triggerRequestCode,
                shape = RoundedCornerShape(14.dp),
                color = if (otpCooldownSec > 0 || sendingCode) palette.surface else palette.blueContainer,
                border = BorderStroke(
                    0.8.dp,
                    if (otpCooldownSec > 0 || sendingCode) palette.border else palette.blue.copy(alpha = 0.35f),
                ),
                modifier = Modifier
                    .height(56.dp)
                    .testTag("orbit-login-get-code-btn"),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 13.dp),
                ) {
                    Text(
                        text = when {
                            sendingCode -> "发送中…"
                            otpCooldownSec > 0 -> "${otpCooldownSec}s"
                            else -> "获取验证码"
                        },
                        style = SolType.Micro.copy(
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = if (otpCooldownSec > 0 || sendingCode) palette.ink3 else palette.blue,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        Text(
            text = "未注册手机号或邮箱通过验证后将自动创建账号并启用内置模型",
            style = SolType.Micro.copy(fontSize = 11.5.sp),
            color = palette.ink3,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        // 3b. Password Field with Eye Show/Hide Toggle
        OutlinedTextField(
            value = password,
            onValueChange = { raw ->
                password = raw.take(128)
                statusMessage = null
                onClearExternalNotice()
            },
            label = { Text(if (isRegisterMode) "设置登录密码（至少 6 位）" else "登录密码") },
            placeholder = { Text(if (isRegisterMode) "建议使用字母与数字组合" else "输入账号密码") },
            singleLine = true,
            enabled = !busy,
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                PasswordEyeButton(
                    visible = passwordVisible,
                    tint = palette.ink2,
                    onToggle = { passwordVisible = !passwordVisible },
                )
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = if (isRegisterMode) ImeAction.Next else ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onNext = { focusManager.moveFocus(FocusDirection.Down) },
                onDone = { submitAuth() },
            ),
            colors = orbitLoginFieldColors(palette),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("orbit-login-password-input"),
        )
    }

    // 4. Registration Extras: Real-Time Password Strength Bar + Confirm Password + Optional Nickname
    AnimatedVisibility(visible = isRegisterMode) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (password.isNotEmpty()) {
                PasswordStrengthBar(palette = palette, strength = strength)
            }

            OutlinedTextField(
                value = confirmPassword,
                onValueChange = { raw ->
                    confirmPassword = raw.take(128)
                    statusMessage = null
                },
                label = { Text("确认密码") },
                placeholder = { Text("再次输入登录密码") },
                singleLine = true,
                enabled = !busy,
                isError = confirmMismatch,
                visualTransformation = if (confirmVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    PasswordEyeButton(
                        visible = confirmVisible,
                        tint = palette.ink2,
                        onToggle = { confirmVisible = !confirmVisible },
                    )
                },
                supportingText = if (confirmPassword.isNotEmpty()) {
                    {
                        Text(
                            text = if (confirmMismatch) "两次输入的密码不一致" else "✓ 两次输入的密码一致",
                            style = SolType.Micro.copy(fontSize = 11.5.sp),
                            color = if (confirmMismatch) palette.red else palette.green,
                        )
                    }
                } else null,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Next,
                ),
                keyboardActions = KeyboardActions(
                    onNext = { focusManager.moveFocus(FocusDirection.Down) },
                ),
                colors = orbitLoginFieldColors(palette),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("orbit-register-confirm-input"),
            )

            OutlinedTextField(
                value = displayName,
                onValueChange = { raw ->
                    displayName = raw.take(24)
                    statusMessage = null
                },
                label = { Text("昵称（选填）") },
                placeholder = { Text("希望助手如何称呼你（1–24 字）") },
                singleLine = true,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { submitAuth() },
                ),
                colors = orbitLoginFieldColors(palette),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("orbit-register-nickname-input"),
            )
        }
    }

    // 5. Terms of Service & Privacy Policy Agreement Row
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = agreedLegal,
            onCheckedChange = {
                agreedLegal = it
                if (it && isError) statusMessage = null
            },
            colors = CheckboxDefaults.colors(
                checkedColor = palette.blue,
                checkmarkColor = palette.onBlue,
                uncheckedColor = palette.ink3,
            ),
            modifier = Modifier
                .size(32.dp)
                .testTag("orbit-auth-agreement-checkbox"),
        )
        Spacer(Modifier.width(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = "我已阅读并同意",
                style = SolType.Micro.copy(fontSize = 12.sp),
                color = palette.ink2,
                modifier = Modifier.clickable { agreedLegal = !agreedLegal },
            )
            Text(
                text = "《用户服务协议》",
                style = SolType.Micro.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    textDecoration = TextDecoration.Underline,
                ),
                color = palette.blue,
                modifier = Modifier
                    .clickable { legalDocDialog = LegalDocKind.TERMS }
                    .testTag("orbit-auth-open-terms"),
            )
            Text(
                text = "与",
                style = SolType.Micro.copy(fontSize = 12.sp),
                color = palette.ink2,
            )
            Text(
                text = "《隐私政策》",
                style = SolType.Micro.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    textDecoration = TextDecoration.Underline,
                ),
                color = palette.blue,
                modifier = Modifier
                    .clickable { legalDocDialog = LegalDocKind.PRIVACY }
                    .testTag("orbit-auth-open-privacy"),
            )
        }
    }

    val feedbackMessage = statusMessage?.takeIf { it.isNotBlank() } ?: externalNotice
    val feedbackIsError = if (!statusMessage.isNullOrBlank()) isError else !externalNotice.isNullOrBlank()
    if (!feedbackMessage.isNullOrBlank()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (feedbackIsError) palette.redSoft else palette.greenSoft,
            border = BorderStroke(
                0.75.dp,
                if (feedbackIsError) palette.red.copy(alpha = 0.35f) else palette.green.copy(alpha = 0.35f),
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = feedbackMessage,
                style = SolType.Micro.copy(fontSize = 12.sp, lineHeight = 17.sp),
                color = if (feedbackIsError) palette.red else palette.green,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }

    // 6. Primary Submit Capsule Button with Loading Spinner
    Surface(
        onClick = ::submitAuth,
        shape = SolShapes.Pill,
        color = if (busy) palette.blue.copy(alpha = 0.72f) else palette.blue,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("orbit-login-submit"),
    ) {
        Row(
            modifier = Modifier.padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(
                    color = palette.onBlue,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = when {
                    busy && isRegisterMode -> "正在创建账号并激活权益…"
                    busy && isOtpMode -> "正在校验验证码…"
                    busy -> "正在验证登录…"
                    isOtpMode -> "验证并登录"
                    isRegisterMode -> "立即注册并登录"
                    else -> "立即登录"
                },
                style = SolType.BodyStrong.copy(fontSize = 15.5.sp),
                color = palette.onBlue,
            )
        }
    }

    // 7. Mainstream 4-Channel Social OAuth Dock (微信 · QQ · 飞书 · Google)
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f), color = palette.hairline)
        Text(
            text = "其他主流方式一键登录",
            style = SolType.Micro.copy(fontSize = 12.sp),
            color = palette.ink3,
        )
        HorizontalDivider(Modifier.weight(1f), color = palette.hairline)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("orbit-social-oauth-row"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        listOf(
            SolAccountAuthManager.AuthProvider.WECHAT,
            SolAccountAuthManager.AuthProvider.QQ,
            SolAccountAuthManager.AuthProvider.FEISHU,
            SolAccountAuthManager.AuthProvider.GOOGLE,
        ).forEach { prov ->
            val loadingThis = oauthBusyProvider == prov
            Surface(
                onClick = { triggerThirdPartyOAuth(prov) },
                shape = RoundedCornerShape(16.dp),
                color = if (palette.isDark) palette.surface else Color.White,
                border = BorderStroke(0.8.dp, palette.border),
                modifier = Modifier
                    .weight(1f)
                    .testTag("orbit-login-${prov.code}"),
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        if (loadingThis) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp), color = providerAccent(prov))
                        } else {
                            when (prov) {
                                SolAccountAuthManager.AuthProvider.WECHAT -> WeChatBrandLogo(22.dp)
                                SolAccountAuthManager.AuthProvider.QQ -> QqBrandLogo(22.dp)
                                SolAccountAuthManager.AuthProvider.FEISHU -> FeishuBrandLogo(22.dp)
                                else -> GoogleBrandLogo(20.dp)
                            }
                        }
                    }
                    Text(
                        text = prov.label,
                        style = SolType.Micro.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                        color = palette.ink2,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }

    legalDocDialog?.let { kind ->
        LegalDocumentDialog(
            palette = palette,
            kind = kind,
            onDismiss = { legalDocDialog = null },
            onAgree = {
                agreedLegal = true
                if (isError) statusMessage = null
                legalDocDialog = null
            },
        )
    }
}

@Composable
private fun PasswordStrengthBar(
    palette: OrbitPalette,
    strength: PasswordStrength,
) {
    val activeColor = when (strength) {
        PasswordStrength.STRONG -> palette.green
        PasswordStrength.MEDIUM -> Color(0xFFE59900)
        else -> palette.red
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (idx in 1..3) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .clip(SolShapes.Pill)
                        .background(if (strength.level >= idx) activeColor else palette.border),
                )
            }
        }
        Text(
            text = when (strength) {
                PasswordStrength.STRONG -> "密码强度：强（安全性高）"
                PasswordStrength.MEDIUM -> "密码强度：中（可进一步加入大小写或符号）"
                else -> "密码强度：弱（建议至少 8 位并包含字母与数字）"
            },
            style = SolType.Micro.copy(fontSize = 11.5.sp),
            color = activeColor,
        )
    }
}

@Composable
private fun PasswordEyeButton(
    visible: Boolean,
    tint: Color,
    onToggle: () -> Unit,
) {
    IconButton(
        onClick = onToggle,
        modifier = Modifier.semantics {
            contentDescription = if (visible) "隐藏密码" else "显示密码"
        },
    ) {
        Canvas(Modifier.size(20.dp)) {
            val w = size.width
            val h = size.height
            val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round)
            drawArc(
                color = tint,
                startAngle = 205f,
                sweepAngle = 130f,
                useCenter = false,
                topLeft = Offset(w * 0.08f, h * 0.22f),
                size = Size(w * 0.84f, h * 0.68f),
                style = stroke,
            )
            drawArc(
                color = tint,
                startAngle = 25f,
                sweepAngle = 130f,
                useCenter = false,
                topLeft = Offset(w * 0.08f, h * 0.10f),
                size = Size(w * 0.84f, h * 0.68f),
                style = stroke,
            )
            drawCircle(
                color = tint,
                radius = w * 0.14f,
                center = Offset(w * 0.50f, h * 0.50f),
                style = stroke,
            )
            if (!visible) {
                drawLine(
                    color = tint,
                    start = Offset(w * 0.18f, h * 0.82f),
                    end = Offset(w * 0.82f, h * 0.18f),
                    strokeWidth = w * 0.09f,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

private enum class LegalDocKind { TERMS, PRIVACY }

@Composable
private fun LegalDocumentDialog(
    palette: OrbitPalette,
    kind: LegalDocKind,
    onDismiss: () -> Unit,
    onAgree: () -> Unit,
) {
    val title = if (kind == LegalDocKind.TERMS) "Sol Next 用户服务协议" else "Sol Next 隐私保护政策"
    val content = if (kind == LegalDocKind.TERMS) {
        """
        欢迎使用 Sol Next 智能个人助理与跨应用自动化服务。为保障您的合法权益，请在注册或登录前仔细阅读本协议：

        一、账号注册与安全规范
        1. 您可使用本人合法持有的手机号码、电子邮箱或系统授权的 Google 账号完成注册与登录。
        2. 请妥善保管您的账号密码。云端仅保存加盐 PBKDF2-HMAC-SHA256 密码摘要，任何工作人员均无法获知您的明文密码。

        二、免费内置模型与智能体服务
        1. 完成正常账号登录后，您即可免费享用 Sol Next 内置的 DeepSeek V4.1 Flash 智能对话与任务模型能力，无需另行申请或填写第三方 API Key；您也可随时在设置中切换自有模型密钥。
        2. 跨应用自动化、AI 电话代接与定时任务功能均在您明确下达指令或手动开启开关后执行，涉及支付、转账、删除等敏感动作默认受安全护盾保护并需您本人确认。

        三、合规使用承诺
        1. 请勿利用本服务从事违反法律法规、侵害他人隐私、批量恶意骚扰或破坏计算机信息系统的行为。
        2. 您可随时在「账号中心」修改昵称、修改登录密码、退出登录或一键永久注销账号。
        """.trimIndent()
    } else {
        """
        Sol Next 始终将用户隐私与端侧数据安全置于首位。我们严格遵循「最小必要、端侧优先、硬件加密、透明可控」原则：

        一、我们收集与加密存储的信息
        1. 账号基础凭证：仅保存您主动提供的手机号或邮箱标识、昵称及高强度单向哈希摘要；本机登录令牌采用 Android Keystore AES-256-GCM 硬件密钥加密保存。
        2. 个人记忆与对话记录：对话历史、任务报告与个人偏好记忆默认保存在您的手机本地沙盒中（核心隐私库经 AES-256-GCM 加密），并在外发云端模型前经过本机隐私防火墙自动脱敏身份证号、银行卡号及密钥信息。

        二、系统权限用途说明
        1. 麦克风与语音：用于 24kHz 端侧神经网络语音识别与实时对话交互。
        2. 无障碍服务与悬浮窗：仅在您发起跨应用任务时用于理解界面结构并完成操作，绝不采集密码输入框内容。
        3. 通知与通话权限：仅在您主动开启通知播报或 AI 电话代接时在端侧工作，验证码数字播报时默认自动隐藏。

        三、您的权利与账号注销
        您可随时在「设置」或「账号中心」清空本地记忆、修改个人资料、修改密码，或点击「永久注销此账号」立即删除云端账号记录及全部会话。
        """.trimIndent()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = if (palette.isDark) palette.surface else Color.White,
        title = {
            Text(title, style = SolType.Title.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = palette.ink)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = content,
                    style = SolType.Body.copy(fontSize = 13.sp, lineHeight = 20.sp),
                    color = palette.ink2,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = palette.ink2)
            }
        },
        confirmButton = {
            TextButton(onClick = onAgree) {
                Text("同意并继续", fontWeight = FontWeight.SemiBold, color = palette.blue)
            }
        },
    )
}

@Composable
private fun EditDisplayNameDialog(
    palette: OrbitPalette,
    authManager: SolAccountAuthManager,
    initialName: String,
    onDismiss: () -> Unit,
    onUpdated: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initialName) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = if (palette.isDark) palette.surface else Color.White,
        title = { Text("修改账号昵称", style = SolType.Title.copy(fontSize = 18.sp), color = palette.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(24); err = null },
                    label = { Text("新昵称（1–24 个字符）") },
                    singleLine = true,
                    enabled = !busy,
                    colors = orbitLoginFieldColors(palette),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!err.isNullOrBlank()) {
                    Text(err.orEmpty(), style = SolType.Micro.copy(fontSize = 12.sp), color = palette.red)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消", color = palette.ink2) }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        val res = authManager.updateDisplayName(name)
                        busy = false
                        if (res.ok) onUpdated(res.message) else err = res.message
                    }
                },
            ) {
                Text(if (busy) "保存中…" else "保存", fontWeight = FontWeight.SemiBold, color = palette.blue)
            }
        },
    )
}

@Composable
private fun ChangePasswordDialog(
    palette: OrbitPalette,
    authManager: SolAccountAuthManager,
    onDismiss: () -> Unit,
    onChanged: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var oldPwd by remember { mutableStateOf("") }
    var newPwd by remember { mutableStateOf("") }
    var confirmPwd by remember { mutableStateOf("") }
    var showPwd by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = if (palette.isDark) palette.surface else Color.White,
        title = { Text("修改登录密码", style = SolType.Title.copy(fontSize = 18.sp), color = palette.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = oldPwd,
                    onValueChange = { oldPwd = it.take(128); err = null },
                    label = { Text("当前原密码") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                    colors = orbitLoginFieldColors(palette),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = newPwd,
                    onValueChange = { newPwd = it.take(128); err = null },
                    label = { Text("新密码（至少 6 位）") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        PasswordEyeButton(showPwd, palette.ink2) { showPwd = !showPwd }
                    },
                    colors = orbitLoginFieldColors(palette),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = confirmPwd,
                    onValueChange = { confirmPwd = it.take(128); err = null },
                    label = { Text("确认新密码") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                    colors = orbitLoginFieldColors(palette),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!err.isNullOrBlank()) {
                    Text(err.orEmpty(), style = SolType.Micro.copy(fontSize = 12.sp), color = palette.red)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消", color = palette.ink2) }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        val res = authManager.changePassword(oldPwd, newPwd, confirmPwd)
                        busy = false
                        if (res.ok) onChanged(res.message) else err = res.message
                    }
                },
            ) {
                Text(if (busy) "提交中…" else "确认修改", fontWeight = FontWeight.SemiBold, color = palette.blue)
            }
        },
    )
}

@Composable
private fun DeleteAccountConfirmDialog(
    palette: OrbitPalette,
    authManager: SolAccountAuthManager,
    requirePassword: Boolean,
    onDismiss: () -> Unit,
    onDeleted: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var pwd by remember { mutableStateOf("") }
    var showPwd by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = if (palette.isDark) palette.surface else Color.White,
        title = { Text("确认永久注销账号？", style = SolType.Title.copy(fontSize = 18.sp), color = palette.red) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "注销后将立即永久删除您的云端账号资料与全部登录会话，并清除本机加密登录凭证。此操作不可恢复。",
                    style = SolType.Body.copy(fontSize = 13.sp, lineHeight = 19.sp),
                    color = palette.ink2,
                )
                if (requirePassword) {
                    OutlinedTextField(
                        value = pwd,
                        onValueChange = { pwd = it.take(128); err = null },
                        label = { Text("输入当前登录密码确认注销") },
                        singleLine = true,
                        enabled = !busy,
                        visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            PasswordEyeButton(showPwd, palette.ink2) { showPwd = !showPwd }
                        },
                        colors = orbitLoginFieldColors(palette),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (!err.isNullOrBlank()) {
                    Text(err.orEmpty(), style = SolType.Micro.copy(fontSize = 12.sp), color = palette.red)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("保留账号", color = palette.ink2) }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        val res = authManager.deleteAccount(pwd)
                        busy = false
                        if (res.ok) onDeleted(res.message) else err = res.message
                    }
                },
            ) {
                Text(if (busy) "正在注销…" else "确认永久注销", fontWeight = FontWeight.SemiBold, color = palette.red)
            }
        },
    )
}

@Composable
private fun orbitLoginFieldColors(palette: OrbitPalette) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = palette.ink,
    unfocusedTextColor = palette.ink,
    focusedBorderColor = palette.blue,
    unfocusedBorderColor = palette.border,
    focusedLabelColor = palette.blue,
    unfocusedLabelColor = palette.ink2,
    focusedPlaceholderColor = palette.ink3,
    unfocusedPlaceholderColor = palette.ink3,
    cursorColor = palette.blue,
    focusedContainerColor = if (palette.isDark) palette.surface else Color.White,
    unfocusedContainerColor = if (palette.isDark) palette.surface else Color.White,
)

private fun providerAccent(provider: SolAccountAuthManager.AuthProvider): Color = when (provider) {
    SolAccountAuthManager.AuthProvider.PHONE -> Color(0xFF1A73E8)
    SolAccountAuthManager.AuthProvider.EMAIL -> Color(0xFF5F6368)
    SolAccountAuthManager.AuthProvider.WECHAT -> Color(0xFF07C160)
    SolAccountAuthManager.AuthProvider.QQ -> Color(0xFF12B7F5)
    SolAccountAuthManager.AuthProvider.FEISHU -> Color(0xFF00B8A9)
    SolAccountAuthManager.AuthProvider.GOOGLE -> Color(0xFF4285F4)
    SolAccountAuthManager.AuthProvider.GITHUB -> Color(0xFF373E47)
}

@Composable
internal fun WeChatBrandLogo(size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val green = Color(0xFF07C160)
        // Rear larger chat bubble
        drawOval(
            color = green,
            topLeft = Offset(w * 0.06f, h * 0.12f),
            size = Size(w * 0.62f, h * 0.50f),
        )
        drawCircle(Color.White, w * 0.045f, Offset(w * 0.27f, h * 0.34f))
        drawCircle(Color.White, w * 0.045f, Offset(w * 0.47f, h * 0.34f))
        // Front overlapping bubble
        drawOval(
            color = Color.White,
            topLeft = Offset(w * 0.36f, h * 0.40f),
            size = Size(w * 0.58f, h * 0.46f),
        )
        drawOval(
            color = green,
            topLeft = Offset(w * 0.39f, h * 0.43f),
            size = Size(w * 0.52f, h * 0.40f),
        )
        drawCircle(Color.White, w * 0.04f, Offset(w * 0.56f, h * 0.61f))
        drawCircle(Color.White, w * 0.04f, Offset(w * 0.74f, h * 0.61f))
    }
}

@Composable
internal fun QqBrandLogo(size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val blue = Color(0xFF12B7F5)
        val dark = Color(0xFF1D2129)
        // Iconic streamlined penguin silhouette
        drawOval(color = dark, topLeft = Offset(w * 0.24f, h * 0.08f), size = Size(w * 0.52f, h * 0.44f))
        drawOval(color = dark, topLeft = Offset(w * 0.16f, h * 0.36f), size = Size(w * 0.68f, h * 0.50f))
        drawOval(color = Color.White, topLeft = Offset(w * 0.31f, h * 0.45f), size = Size(w * 0.38f, h * 0.36f))
        // Eyes
        drawCircle(Color.White, w * 0.055f, Offset(w * 0.41f, h * 0.26f))
        drawCircle(Color.White, w * 0.055f, Offset(w * 0.59f, h * 0.26f))
        drawCircle(dark, w * 0.025f, Offset(w * 0.42f, h * 0.26f))
        drawCircle(dark, w * 0.025f, Offset(w * 0.58f, h * 0.26f))
        // Beak + signature bright scarf
        drawOval(color = Color(0xFFFFB200), topLeft = Offset(w * 0.37f, h * 0.31f), size = Size(w * 0.26f, h * 0.11f))
        drawRoundRect(
            color = blue,
            topLeft = Offset(w * 0.24f, h * 0.42f),
            size = Size(w * 0.52f, h * 0.11f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.06f, w * 0.06f),
        )
        // Feet
        drawOval(color = Color(0xFFFFB200), topLeft = Offset(w * 0.22f, h * 0.80f), size = Size(w * 0.22f, h * 0.12f))
        drawOval(color = Color(0xFFFFB200), topLeft = Offset(w * 0.56f, h * 0.80f), size = Size(w * 0.22f, h * 0.12f))
    }
}

@Composable
internal fun FeishuBrandLogo(size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val upperWing = Path().apply {
            moveTo(w * 0.14f, h * 0.22f)
            lineTo(w * 0.86f, h * 0.48f)
            lineTo(w * 0.42f, h * 0.56f)
            close()
        }
        val lowerWing = Path().apply {
            moveTo(w * 0.14f, h * 0.22f)
            lineTo(w * 0.42f, h * 0.56f)
            lineTo(w * 0.32f, h * 0.86f)
            close()
        }
        val accentTail = Path().apply {
            moveTo(w * 0.42f, h * 0.56f)
            lineTo(w * 0.86f, h * 0.48f)
            lineTo(w * 0.32f, h * 0.86f)
            close()
        }
        drawPath(upperWing, Color(0xFF00D6B9))
        drawPath(lowerWing, Color(0xFF3370FF))
        drawPath(accentTail, Color(0xFF1456F0))
    }
}

@Composable
internal fun GoogleBrandLogo(size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.19f
        val pad = sw * 0.65f
        val arcSize = Size(w - pad * 2, h - pad * 2)
        val topLeft = Offset(pad, pad)
        val st = Stroke(width = sw, cap = StrokeCap.Butt)
        drawArc(Color(0xFFEA4335), 215f, 105f, false, topLeft, arcSize, style = st)
        drawArc(Color(0xFFFBBC05), 145f, 72f, false, topLeft, arcSize, style = st)
        drawArc(Color(0xFF34A853), 42f, 105f, false, topLeft, arcSize, style = st)
        drawArc(Color(0xFF4285F4), -10f, 55f, false, topLeft, arcSize, style = st)
        drawLine(Color(0xFF4285F4), Offset(w * 0.50f, h * 0.50f), Offset(w - pad * 0.45f, h * 0.50f), sw * 0.92f)
    }
}
