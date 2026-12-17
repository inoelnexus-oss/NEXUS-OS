package me.champdev.weblock

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.hypot

/**
 * Protección parental avanzada para perfiles de adultos y Zona Adultos (+18):
 * - PIN numérico (disponible siempre).
 * - Patrón táctil 3x3 + Huella biométrica (exclusivo de Nexus VIP · 10 USDT/mes).
 */
object AdultParentalLock {

    const val HUB_SCOPE_ID = "adult_hub_18"
    private const val PREFS_NAME = "nexus_adult_lock_prefs"

    private fun dp(c: Context, v: Int): Int = Home.dp(c, v.toFloat())

    @JvmStatic
    fun hashSecret(scopeId: String, rawSecret: String): String {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val digest = md.digest("nexus_lock:$scopeId:${rawSecret.trim()}".toByteArray(StandardCharsets.UTF_8))
            buildString(digest.size * 2) {
                for (b in digest) append(String.format(Locale.US, "%02x", b.toInt() and 0xff))
            }
        } catch (_: Exception) {
            Integer.toHexString("$scopeId:$rawSecret".hashCode())
        }
    }

    @JvmStatic
    fun isPatternValid(patternNodes: String?): Boolean {
        if (patternNodes.isNullOrBlank()) return false
        val parts = patternNodes.split("-").mapNotNull { it.toIntOrNull() }.distinct()
        return parts.size >= 4 && parts.all { it in 0..8 }
    }

    @JvmStatic
    fun getHubPatternHash(context: Context?): String {
        val ctx = context ?: App.app ?: return ""
        return ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("hub_pattern_hash", "").orEmpty()
    }

    @JvmStatic
    fun setHubPattern(context: Context, rawPattern: String) {
        val clean = rawPattern.trim()
        val hash = if (isPatternValid(clean)) hashSecret(HUB_SCOPE_ID, clean) else ""
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("hub_pattern_hash", hash)
            .apply()
    }

    @JvmStatic
    fun isHubFingerprintEnabled(context: Context?): Boolean {
        val ctx = context ?: App.app ?: return false
        return ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("hub_fingerprint_on", false)
    }

    @JvmStatic
    fun setHubFingerprintEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("hub_fingerprint_on", enabled)
            .apply()
    }

    @JvmStatic
    fun isBiometricAvailable(context: Context?): Boolean {
        val ctx = context ?: return false
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                val bm = ctx.getSystemService(BiometricManager::class.java) ?: return false
                val res = bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK)
                res == BiometricManager.BIOMETRIC_SUCCESS
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                val bm = ctx.getSystemService(BiometricManager::class.java) ?: return false
                @Suppress("DEPRECATION")
                bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
                ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
            }
            else -> false
        }
    }

    @JvmStatic
    fun authenticateBiometric(
        activity: Activity,
        title: String,
        subtitle: String,
        onSuccess: Runnable,
        onFallback: Runnable
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !isBiometricAvailable(activity)) {
            onFallback.run()
            return
        }
        try {
            val cancel = CancellationSignal()
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButton("Usar Patrón o PIN", activity.mainExecutor) { _, _ ->
                    onFallback.run()
                }
                .build()

            prompt.authenticate(cancel, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    activity.runOnUiThread { onSuccess.run() }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    activity.runOnUiThread { onFallback.run() }
                }

                override fun onAuthenticationFailed() {
                    activity.runOnUiThread {
                        Toast.makeText(activity, "Huella no reconocida, intenta de nuevo", Toast.LENGTH_SHORT).show()
                    }
                }
            })
        } catch (_: Throwable) {
            onFallback.run()
        }
    }

    @JvmStatic
    fun verifyAdultProtection(
        activity: Activity?,
        scopeId: String,
        title: String,
        subtitle: String,
        hasPin: Boolean,
        pinVerifier: (String) -> Boolean,
        patternHash: String?,
        fingerprintEnabled: Boolean,
        onUnlocked: Runnable
    ) {
        if (activity == null || activity.isFinishing) return
        val vipUnlocked = NexusVipEntitlements.canUseBiometricOrPatternLock(activity)
        val hasPattern = vipUnlocked && !patternHash.isNullOrBlank()
        val hasBio = vipUnlocked && fingerprintEnabled && isBiometricAvailable(activity)

        if (!hasPin && !hasPattern && !hasBio) {
            onUnlocked.run()
            return
        }

        val showPinPrompt: () -> Unit = {
            if (!hasPin) {
                Toast.makeText(activity, "Autenticación requerida para continuar.", Toast.LENGTH_SHORT).show()
            } else {
                val input = EditText(activity).apply {
                    hint = "PIN de 4-8 dígitos"
                    inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                    gravity = Gravity.CENTER
                    textSize = 20f
                }
                AlertDialog.Builder(activity)
                    .setTitle("🔒 $title")
                    .setMessage(subtitle)
                    .setView(WebActivity.box(activity, input))
                    .setPositiveButton("Desbloquear") { _, _ ->
                        if (pinVerifier(input.text.toString())) {
                            onUnlocked.run()
                        } else {
                            Toast.makeText(activity, "❌ PIN incorrecto", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }

        val showPatternPrompt: () -> Unit = {
            if (!hasPattern) {
                showPinPrompt()
            } else {
                showPatternVerifyDialog(
                    activity = activity,
                    scopeId = scopeId,
                    title = title,
                    subtitle = "Dibuja tu patrón de desbloqueo",
                    expectedHash = patternHash!!,
                    canUsePinFallback = hasPin,
                    onUsePin = showPinPrompt,
                    onUnlocked = onUnlocked
                )
            }
        }

        if (hasBio) {
            authenticateBiometric(
                activity = activity,
                title = "🔒 $title",
                subtitle = "Verifica tu huella para acceder · $subtitle",
                onSuccess = onUnlocked,
                onFallback = Runnable {
                    if (hasPattern) showPatternPrompt()
                    else if (hasPin) showPinPrompt()
                }
            )
        } else if (hasPattern) {
            showPatternPrompt()
        } else {
            showPinPrompt()
        }
    }

    @JvmStatic
    fun showPatternVerifyDialog(
        activity: Activity,
        scopeId: String,
        title: String,
        subtitle: String,
        expectedHash: String,
        canUsePinFallback: Boolean,
        onUsePin: () -> Unit,
        onUnlocked: Runnable
    ) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Home.BG)
            setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14))
        }
        val statusTv = TextView(activity).apply {
            text = subtitle
            setTextColor(Home.TEXT)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(activity, 10))
        }
        box.addView(statusTv)

        var dialog: AlertDialog? = null
        val lockView = PatternLockView(activity) { rawPattern ->
            if (!isPatternValid(rawPattern)) {
                statusTv.text = "Une al menos 4 puntos para validar el patrón"
                statusTv.setTextColor(Home.AMBER)
                return@PatternLockView
            }
            if (hashSecret(scopeId, rawPattern) == expectedHash) {
                dialog?.dismiss()
                onUnlocked.run()
            } else {
                statusTv.text = "❌ Patrón incorrecto · Intenta de nuevo"
                statusTv.setTextColor(0xFFF87171.toInt())
            }
        }
        val sizePx = dp(activity, 248)
        box.addView(lockView, LinearLayout.LayoutParams(sizePx, sizePx))

        val builder = AlertDialog.Builder(activity)
            .setTitle("🔐 $title")
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
        if (canUsePinFallback) {
            builder.setNeutralButton("Usar PIN") { _, _ -> onUsePin() }
        }
        dialog = builder.create()
        dialog.show()
    }

    @JvmStatic
    fun showPatternCreateDialog(
        activity: Activity,
        scopeId: String,
        title: String,
        onPatternSaved: (String) -> Unit
    ) {
        if (!NexusVipEntitlements.canUseBiometricOrPatternLock(activity)) {
            NexusVipEntitlements.showVipUpgradeDialog(
                activity,
                "El bloqueo parental con Patrón 3x3 y Huella dactilar para perfiles adultos es exclusivo de Nexus VIP (10 USDT/mes)."
            )
            return
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Home.BG)
            setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14))
        }
        val statusTv = TextView(activity).apply {
            text = "Dibuja un patrón conectando al menos 4 puntos"
            setTextColor(Home.ACCENT_LIGHT)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(activity, 10))
        }
        box.addView(statusTv)

        val firstPattern = arrayOf("")
        var dialog: AlertDialog? = null
        val lockView = PatternLockView(activity) { rawPattern ->
            if (!isPatternValid(rawPattern)) {
                statusTv.text = "Conecta al menos 4 puntos para mayor seguridad"
                statusTv.setTextColor(Home.AMBER)
                return@PatternLockView
            }
            if (firstPattern[0].isEmpty()) {
                firstPattern[0] = rawPattern
                statusTv.text = "✓ Dibuja el mismo patrón otra vez para confirmar"
                statusTv.setTextColor(Home.GREEN)
            } else if (firstPattern[0] == rawPattern) {
                val hashed = hashSecret(scopeId, rawPattern)
                dialog?.dismiss()
                onPatternSaved(hashed)
                Toast.makeText(activity, "✓ Patrón parental guardado", Toast.LENGTH_SHORT).show()
            } else {
                firstPattern[0] = ""
                statusTv.text = "❌ No coincide. Dibuja el nuevo patrón otra vez"
                statusTv.setTextColor(0xFFF87171.toInt())
            }
        }
        val sizePx = dp(activity, 248)
        box.addView(lockView, LinearLayout.LayoutParams(sizePx, sizePx))

        dialog = AlertDialog.Builder(activity)
            .setTitle("🔐 $title")
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.show()
    }

    @JvmStatic
    fun showHubSecuritySetupDialog(activity: Home?) {
        if (activity == null || activity.isFinishing) return
        val vip = NexusVipEntitlements.canUseBiometricOrPatternLock(activity)
        val hasPin = AdultSection.hasPin()
        val hasPattern = !getHubPatternHash(activity).isEmpty()
        val hasBio = isHubFingerprintEnabled(activity)

        val scroll = ScrollView(activity)
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Home.BG)
            setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14))
        }
        scroll.addView(box)

        box.addView(TextView(activity).apply {
            text = "Protección Parental Zona Adultos (+18)\nPuedes combinar PIN, Patrón 3x3 y Huella dactilar."
            setTextColor(Home.MUTED)
            textSize = 12.5f
            setPadding(0, 0, 0, dp(activity, 10))
        })

        val pinInput = EditText(activity).apply {
            hint = if (hasPin) "PIN activo (escribe 4-8 dígitos para cambiar)" else "Nuevo PIN numérico (4-8 dígitos)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            gravity = Gravity.CENTER
            setTextColor(Home.TEXT)
            setHintTextColor(Home.MUTED)
            background = Home.roundedCard(Home.CARD, Home.BORDER, dp(activity, 10))
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
        }
        box.addView(pinInput)

        val clearPinFlag = booleanArrayOf(false)
        if (hasPin) {
            val clearPinBtn = TextView(activity).apply {
                text = "🔓 Quitar PIN actual (+18)"
                setTextColor(0xFFF87171.toInt())
                textSize = 12.5f
                gravity = Gravity.CENTER
                setPadding(dp(activity, 12), dp(activity, 9), dp(activity, 12), dp(activity, 9))
                background = Home.roundedCard(Home.CARD_HI, 0xFFF87171.toInt(), dp(activity, 10))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(activity, 8) }
                setOnClickListener {
                    clearPinFlag[0] = true
                    pinInput.setText("")
                    text = "✓ El PIN se quitará al guardar"
                    isEnabled = false
                }
            }
            box.addView(clearPinBtn)
        }

        val bioCheck = CheckBox(activity).apply {
            text = (if (vip) "🖐️ " else "👑 VIP · 🖐️ ") + "Desbloqueo con Huella biométrica (+18)"
            setTextColor(if (vip) Home.TEXT else Home.AMBER)
            isChecked = vip && hasBio
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(activity, 12) }
            setOnCheckedChangeListener { _, checked ->
                if (checked && !NexusVipEntitlements.canUseBiometricOrPatternLock(activity)) {
                    isChecked = false
                    NexusVipEntitlements.showVipUpgradeDialog(
                        activity,
                        "La protección parental con Huella biométrica está disponible con Nexus VIP (10 USDT/mes)."
                    )
                } else if (checked && !isBiometricAvailable(activity)) {
                    isChecked = false
                    Toast.makeText(activity, "Este dispositivo no tiene sensor de huella configurado.", Toast.LENGTH_LONG).show()
                }
            }
        }
        box.addView(bioCheck)

        val patternBtn = TextView(activity).apply {
            text = (if (vip) "🔐 " else "👑 VIP · 🔐 ") +
                if (hasPattern) "Patrón 3x3 activo (toca para cambiar)" else "Configurar Patrón táctil 3x3 (+18)"
            setTextColor(if (vip) Home.ACCENT_LIGHT else Home.AMBER)
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(activity, 12), dp(activity, 11), dp(activity, 12), dp(activity, 11))
            background = Home.roundedCard(Home.CARD_HI, if (vip) Home.ACCENT_LIGHT else Home.AMBER, dp(activity, 10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(activity, 10) }
            setOnClickListener {
                showPatternCreateDialog(activity, HUB_SCOPE_ID, "Patrón Zona Adultos (+18)") { hashed ->
                    activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString("hub_pattern_hash", hashed)
                        .apply()
                    text = "🔐 Patrón 3x3 actualizado ✓"
                }
            }
        }
        box.addView(patternBtn)

        if (hasPattern && vip) {
            box.addView(TextView(activity).apply {
                text = "🔓 Quitar Patrón 3x3 (+18)"
                setTextColor(0xFFF87171.toInt())
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(dp(activity, 10), dp(activity, 8), dp(activity, 10), dp(activity, 8))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(activity, 6) }
                setOnClickListener {
                    setHubPattern(activity, "")
                    Toast.makeText(activity, "Patrón +18 eliminado", Toast.LENGTH_SHORT).show()
                    patternBtn.text = "🔐 Configurar Patrón táctil 3x3 (+18)"
                }
            })
        }

        AlertDialog.Builder(activity)
            .setTitle("🛡️ Seguridad Parental (+18)")
            .setView(scroll)
            .setPositiveButton("Guardar") { _, _ ->
                val rawPin = pinInput.text.toString().trim()
                if (rawPin.isNotEmpty() && rawPin.length < 4) {
                    Toast.makeText(activity, "El PIN debe tener mínimo 4 dígitos", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (clearPinFlag[0]) {
                    AdultSection.clearPin()
                } else if (rawPin.isNotEmpty()) {
                    AdultSection.setPin(rawPin)
                }
                if (vip) {
                    setHubFingerprintEnabled(activity, bioCheck.isChecked)
                }
                Toast.makeText(activity, "✓ Protección parental actualizada", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Vista táctil personalizada de Patrón 3x3 con nodos iluminados y trazado fluido.
     */
    class PatternLockView(
        context: Context,
        private val onComplete: (String) -> Unit
    ) : View(context) {

        private val selected = ArrayList<Int>(9)
        private var dragX = -1f
        private var dragY = -1f
        private var tracking = false

        private val dotIdlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF334155.toInt()
            style = Paint.Style.FILL
        }
        private val dotActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Home.ACCENT_LIGHT
            style = Paint.Style.FILL
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Home.ACCENT
            style = Paint.Style.STROKE
            strokeWidth = Home.dp(context, 2.5f).toFloat()
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Home.ACCENT_LIGHT
            style = Paint.Style.STROKE
            strokeWidth = Home.dp(context, 4f).toFloat()
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Home.CARD
            style = Paint.Style.FILL
        }

        private fun nodeCenter(idx: Int): Pair<Float, Float> {
            val col = idx % 3
            val row = idx / 3
            val pad = width * 0.2f
            val stepX = (width - pad * 2f) / 2f
            val stepY = (height - pad * 2f) / 2f
            return Pair(pad + col * stepX, pad + row * stepY)
        }

        private fun hitNode(x: Float, y: Float): Int {
            val hitR = (minOf(width, height) / 6.2f).coerceAtLeast(dp(context, 22).toFloat())
            for (i in 0..8) {
                val (cx, cy) = nodeCenter(i)
                if (hypot(x - cx, y - cy) <= hitR) return i
            }
            return -1
        }

        private fun appendWithMidpoint(nextIdx: Int) {
            if (selected.contains(nextIdx)) return
            val last = selected.lastOrNull()
            if (last != null) {
                val r1 = last / 3
                val c1 = last % 3
                val r2 = nextIdx / 3
                val c2 = nextIdx % 3
                if ((r1 + r2) % 2 == 0 && (c1 + c2) % 2 == 0) {
                    val mid = ((r1 + r2) / 2) * 3 + ((c1 + c2) / 2)
                    if (mid != last && mid != nextIdx && !selected.contains(mid)) {
                        selected.add(mid)
                    }
                }
            }
            selected.add(nextIdx)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    selected.clear()
                    tracking = true
                    dragX = event.x
                    dragY = event.y
                    val hit = hitNode(event.x, event.y)
                    if (hit >= 0) appendWithMidpoint(hit)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!tracking) return false
                    dragX = event.x
                    dragY = event.y
                    val hit = hitNode(event.x, event.y)
                    if (hit >= 0) appendWithMidpoint(hit)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    tracking = false
                    if (selected.isNotEmpty()) {
                        val patternStr = selected.joinToString("-")
                        onComplete(patternStr)
                    }
                    postDelayed({
                        if (!tracking) {
                            selected.clear()
                            invalidate()
                        }
                    }, 220L)
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val corner = dp(context, 16).toFloat()
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), corner, corner, bgPaint)

            if (selected.isNotEmpty()) {
                val path = Path()
                for (i in selected.indices) {
                    val (cx, cy) = nodeCenter(selected[i])
                    if (i == 0) path.moveTo(cx, cy) else path.lineTo(cx, cy)
                }
                if (tracking && dragX >= 0f && dragY >= 0f) {
                    path.lineTo(dragX, dragY)
                }
                canvas.drawPath(path, linePaint)
            }

            val baseR = dp(context, 7).toFloat()
            val activeRingR = dp(context, 18).toFloat()
            for (i in 0..8) {
                val (cx, cy) = nodeCenter(i)
                val isSel = selected.contains(i)
                if (isSel) {
                    canvas.drawCircle(cx, cy, activeRingR, ringPaint)
                    canvas.drawCircle(cx, cy, baseR * 1.3f, dotActivePaint)
                } else {
                    canvas.drawCircle(cx, cy, baseR, dotIdlePaint)
                }
            }
        }
    }
}
