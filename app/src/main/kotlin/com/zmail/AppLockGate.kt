package com.zmail

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zmail.core.designsystem.ZmailBrandPanel
import com.zmail.core.designsystem.ZmailTheme
import com.zmail.core.storage.AppLockPinHasher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AppLockOverlay(
    pinHash: String,
    pinSalt: String,
    pinLength: Int = 0,
    onUnlocked: () -> Unit
) {
    val colors = ZmailTheme.colors
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var enteredPin by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var verifying by remember { mutableStateOf(false) }
    var activeBioSignal by remember { mutableStateOf<CancellationSignal?>(null) }
    val hasPin = pinHash.isNotBlank() && pinSalt.isNotBlank()
    val dotCount = if (pinLength in 4..6) pinLength else 6
    val canBiometric = remember(context) { isBiometricAvailable(context) }

    DisposableEffect(Unit) {
        onDispose {
            activeBioSignal?.cancel()
            activeBioSignal = null
        }
    }

    fun triggerBiometric() {
        val activity = context as? Activity ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        activeBioSignal?.cancel()
        val signal = CancellationSignal()
        activeBioSignal = signal
        val builder = BiometricPrompt.Builder(activity)
            .setTitle("解锁 Mailtavi lite")
            .setSubtitle("验证身份以访问本地邮箱账号与密钥")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            builder.setNegativeButton(if (hasPin) "使用 PIN" else "取消", activity.mainExecutor) { _, _ -> }
        }
        val prompt = builder.build()
        runCatching {
            prompt.authenticate(
                signal,
                activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        if (activeBioSignal !== signal || signal.isCanceled) return
                        activeBioSignal = null
                        onUnlocked()
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        if (activeBioSignal !== signal) return
                        activeBioSignal = null
                        if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
                            errorCode != BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                        ) {
                            errorMsg = errString?.toString()
                        }
                    }
                }
            )
        }
    }

    fun verifyPinAsync(candidate: String) {
        val exactMode = pinLength in 4..6
        val shouldVerify = if (exactMode) candidate.length == pinLength else candidate.length in 4..6
        if (!shouldVerify || verifying) return
        verifying = true
        coroutineScope.launch {
            val ok = withContext(Dispatchers.Default) {
                AppLockPinHasher.verifyPin(candidate, pinHash, pinSalt)
            }
            verifying = false
            if (ok) {
                activeBioSignal?.cancel()
                activeBioSignal = null
                onUnlocked()
            } else if (exactMode || candidate.length >= 6) {
                errorMsg = "PIN 码不正确，请重试"
                enteredPin = ""
            }
        }
    }

    LaunchedEffect(canBiometric) {
        if (canBiometric) triggerBiometric()
    }

    BackHandler(enabled = true) {}

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {},
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.systemBarsPadding().widthIn(max = 440.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ZmailBrandPanel(
                title = "Mailtavi lite 已锁定",
                description = when {
                    hasPin && canBiometric -> "输入 PIN 码或使用生物识别"
                    hasPin -> "输入 PIN 码解锁邮箱"
                    else -> "使用生物识别或系统锁屏解锁"
                }
            )
            if (hasPin) {
                // PIN dots indicator
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(dotCount) { idx ->
                        val filled = idx < enteredPin.length
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(if (filled) colors.primary else colors.surfaceSoft)
                                .border(1.dp, if (filled) colors.primary else colors.cardBorder, CircleShape)
                        )
                    }
                }
                if (errorMsg != null) {
                    Text(errorMsg!!, style = MaterialTheme.typography.labelSmall, color = colors.rose)
                } else if (verifying) {
                    Text("正在验证…", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                }
                Spacer(Modifier.height(4.dp))
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("BIO", "0", "DEL")
                )
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    rows.forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                            row.forEach { key ->
                                when (key) {
                                    "BIO" -> {
                                        Surface(
                                            shape = CircleShape,
                                            color = if (canBiometric) colors.primarySoft else colors.canvas,
                                            onClick = { if (canBiometric) triggerBiometric() },
                                            enabled = canBiometric,
                                            modifier = Modifier.size(64.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                if (canBiometric) {
                                                    Icon(Icons.Default.Fingerprint, contentDescription = "生物识别", tint = colors.primary, modifier = Modifier.size(28.dp))
                                                }
                                            }
                                        }
                                    }
                                    "DEL" -> {
                                        Surface(
                                            shape = CircleShape,
                                            color = colors.surfaceSoft,
                                            enabled = !verifying,
                                            onClick = {
                                                if (enteredPin.isNotEmpty()) {
                                                    enteredPin = enteredPin.dropLast(1)
                                                    errorMsg = null
                                                }
                                            },
                                            modifier = Modifier.size(64.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "退格", tint = colors.inkPrimary, modifier = Modifier.size(22.dp))
                                            }
                                        }
                                    }
                                    else -> {
                                        Surface(
                                            shape = CircleShape,
                                            color = colors.card,
                                            enabled = !verifying,
                                            onClick = {
                                                if (enteredPin.length < dotCount) {
                                                    val next = enteredPin + key
                                                    enteredPin = next
                                                    errorMsg = null
                                                    verifyPinAsync(next)
                                                }
                                            },
                                            modifier = Modifier.size(64.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = key,
                                                    fontSize = 22.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = colors.inkPrimary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Spacer(Modifier.height(8.dp))
                if (canBiometric) {
                    Button(
                        onClick = { triggerBiometric() },
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary)
                    ) {
                        Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("生物识别解锁")
                    }
                } else {
                    Text(
                        text = "当前设备未配置生物识别或 PIN 码",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.rose
                    )
                }
            }
        }
    }
}

fun isBiometricAvailable(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val mgr = context.getSystemService(BiometricManager::class.java) ?: return@runCatching false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val auths = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                mgr.canAuthenticate(auths) == BiometricManager.BIOMETRIC_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                mgr.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
            }
        } else {
            true
        }
    }.getOrDefault(false)
}
