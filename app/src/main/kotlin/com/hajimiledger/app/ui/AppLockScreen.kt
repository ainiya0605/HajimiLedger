package com.hajimiledger.app.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hajimiledger.app.security.AppLockManager
import com.hajimiledger.app.ui.theme.HajimiIcons

@Composable
fun AppLockScreen(
    onLaunchingSystemUnlock: () -> Unit,
    onSystemUnlockFinished: (succeeded: Boolean) -> Unit
) {
    val context = LocalContext.current
    var statusText by remember { mutableStateOf<String?>(null) }
    var autoTriggered by remember { mutableStateOf(false) }

    val unlockLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            onSystemUnlockFinished(true)
        } else {
            statusText = "验证未完成，请点击下方按钮重新解锁"
            onSystemUnlockFinished(false)
        }
    }

    val launchUnlock: () -> Unit = {
        statusText = null
        val intent = AppLockManager.createUnlockIntent(context)
        if (intent == null) {
            onSystemUnlockFinished(true)
        } else {
            onLaunchingSystemUnlock()
            runCatching {
                unlockLauncher.launch(intent)
            }.onFailure { err ->
                statusText = err.message ?: "无法调起系统解锁界面，请重试"
                onSystemUnlockFinished(false)
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!autoTriggered) {
            autoTriggered = true
            launchUnlock()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Icon(
                    imageVector = HajimiIcons.Lock,
                    contentDescription = "应用已锁定",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(44.dp)
                )
                Text(
                    text = "基米记米已锁定",
                    style = MaterialTheme.typography.headlineSmall
                )
                Text(
                    text = "将调用手机系统锁屏方式（指纹 / 面容 / 密码）验证身份",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                statusText?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Button(
                    onClick = launchUnlock,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("点击验证解锁", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
