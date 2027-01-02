package me.champdev.weblock

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

private fun tryPlatformBiometricAuth(
    ctx: Context,
    onSuccess: () -> Unit,
    onError: (String) -> Unit
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
        onError("Huella no disponible en esta versión de Android. Usa tu PIN.")
        return
    }
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val bm = ctx.getSystemService(BiometricManager::class.java)
            @Suppress("DEPRECATION")
            val can = bm?.canAuthenticate() ?: BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE
            if (can != BiometricManager.BIOMETRIC_SUCCESS) {
                onError("No hay huella configurada en el dispositivo. Usa tu PIN.")
                return
            }
        }
        val executor = ContextCompat.getMainExecutor(ctx)
        val signal = CancellationSignal()
        val prompt = BiometricPrompt.Builder(ctx)
            .setTitle("Bóveda Oculta · Nexus Launcher")
            .setSubtitle("Confirma tu identidad para ver apps ocultas")
            .setNegativeButton("Usar PIN", executor) { _, _ -> }
            .build()
        prompt.authenticate(
            signal,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                    ) {
                        onError(errString?.toString() ?: "Error biométrico")
                    }
                }
            }
        )
    } catch (_: Throwable) {
        onError("Huella no disponible. Usa tu PIN.")
    }
}

@Composable
fun NexusLauncherVaultDialog(
    visible: Boolean,
    config: LauncherConfig,
    allApps: List<GamerAppItem>,
    accent: Color,
    onClose: () -> Unit,
    onLaunchApp: (GamerAppItem) -> Unit,
    onUnhideApp: (GamerAppItem) -> Unit
) {
    val ctx = LocalContext.current
    var hasPin by remember(visible) { mutableStateOf(NexusLauncherConfigStore.hasVaultPin(ctx)) }
    var unlocked by remember(visible) { mutableStateOf(false) }
    var pinInput by remember(visible) { mutableStateOf("") }
    var pinConfirm by remember(visible) { mutableStateOf("") }
    var errorMsg by remember(visible) { mutableStateOf("") }

    val hiddenApps = remember(allApps, config.hiddenKeys) {
        allApps.filter { config.hiddenKeys.contains(it.key) }
    }

    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.78f))
                .clickable(onClick = onClose)
                .padding(20.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFF0A1224),
                border = BorderStroke(1.5.dp, accent.copy(alpha = 0.55f)),
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .clickable(enabled = false) {}
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(
                                if (unlocked) Icons.Filled.LockOpen else Icons.Filled.Lock,
                                contentDescription = null,
                                tint = accent
                            )
                            Text(
                                text = when {
                                    !hasPin -> "Crear PIN de Bóveda Oculta"
                                    !unlocked -> "Bóveda Oculta"
                                    else -> "Apps Ocultas (${hiddenApps.size})"
                                },
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IconButton(onClick = onClose) {
                            Icon(Icons.Filled.Close, contentDescription = "Cerrar bóveda", tint = Color.White)
                        }
                    }

                    if (!hasPin) {
                        Text(
                            "Elige un PIN de 4 a 8 dígitos para proteger tus aplicaciones ocultas. Se guarda cifrado (SHA-256 con sal).",
                            color = Color(0xFFCBD5E1),
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedTextField(
                            value = pinInput,
                            onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) pinInput = it },
                            label = { Text("Nuevo PIN") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = accent
                            ),
                            modifier = Modifier.fillMaxWidth().testTag("vault_new_pin_input")
                        )
                        OutlinedTextField(
                            value = pinConfirm,
                            onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) pinConfirm = it },
                            label = { Text("Confirmar PIN") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = accent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (errorMsg.isNotEmpty()) Text(errorMsg, color = Color(0xFFF87171), style = MaterialTheme.typography.bodySmall)
                        Button(
                            onClick = {
                                when {
                                    pinInput.length < 4 -> errorMsg = "El PIN debe tener al menos 4 dígitos."
                                    pinInput != pinConfirm -> errorMsg = "Los PIN no coinciden."
                                    else -> {
                                        NexusLauncherConfigStore.setVaultPin(ctx, pinInput)
                                        hasPin = true
                                        unlocked = true
                                        errorMsg = ""
                                        Toast.makeText(ctx, "PIN de bóveda creado", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF040A16)),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) {
                            Text("Guardar PIN y abrir", fontWeight = FontWeight.Bold)
                        }
                    } else if (!unlocked) {
                        OutlinedTextField(
                            value = pinInput,
                            onValueChange = { if (it.length <= 8 && it.all(Char::isDigit)) pinInput = it },
                            label = { Text("Introduce tu PIN") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = accent
                            ),
                            modifier = Modifier.fillMaxWidth().testTag("vault_pin_input")
                        )
                        if (errorMsg.isNotEmpty()) Text(errorMsg, color = Color(0xFFF87171), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    if (NexusLauncherConfigStore.verifyVaultPin(ctx, pinInput)) {
                                        unlocked = true
                                        errorMsg = ""
                                    } else {
                                        errorMsg = "PIN incorrecto."
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF040A16)),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            ) {
                                Text("Desbloquear", fontWeight = FontWeight.Bold)
                            }
                            if (config.vaultUseBiometric) {
                                OutlinedButton(
                                    onClick = {
                                        tryPlatformBiometricAuth(
                                            ctx = ctx,
                                            onSuccess = { unlocked = true; errorMsg = "" },
                                            onError = { errorMsg = it }
                                        )
                                    },
                                    border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Filled.Fingerprint, contentDescription = "Usar huella", tint = accent)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Huella", color = Color.White)
                                }
                            }
                        }
                    } else {
                        if (hiddenApps.isEmpty()) {
                            Text(
                                "No tienes apps ocultas todavía. Mantén pulsado cualquier icono del Launcher y elige «Ocultar en bóveda».",
                                color = Color(0xFFCBD5E1),
                                style = MaterialTheme.typography.bodySmall
                            )
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.heightIn(max = 360.dp)
                            ) {
                                items(hiddenApps, key = { it.key }) { item ->
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = Color.White.copy(alpha = 0.06f),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            item.icon?.let {
                                                Image(
                                                    bitmap = it.asImageBitmap(),
                                                    contentDescription = item.displayLabel,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                                                )
                                            }
                                            Text(item.displayLabel, color = Color.White, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                                            IconButton(onClick = { onUnhideApp(item) }) {
                                                Icon(Icons.Filled.Visibility, contentDescription = "Mostrar en Launcher", tint = accent)
                                            }
                                            IconButton(onClick = { onLaunchApp(item); onClose() }) {
                                                Icon(Icons.Filled.PlayArrow, contentDescription = "Abrir", tint = Color.White)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        OutlinedButton(
                            onClick = { unlocked = false; pinInput = "" },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) {
                            Text("Bloquear ahora", color = Color.White)
                        }
                    }
                }
            }
        }
    }
}
