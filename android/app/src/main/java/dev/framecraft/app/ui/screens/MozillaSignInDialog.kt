package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.framecraft.app.connect.MozillaService
import dev.framecraft.app.connect.MozillaSignIn
import dev.framecraft.app.ui.components.AppPrimaryButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun MozillaSignInDialog(
    context: Context,
    initialEmail: String = "",
    onDismiss: () -> Unit,
    onAdded: () -> Unit,
) {
    val ctx = context.applicationContext ?: context
    val scope = rememberCoroutineScope()
    var view by remember { mutableStateOf<MozillaSignIn?>(null) }
    var email by remember { mutableStateOf(initialEmail) }
    var password by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    val current = view
    LaunchedEffect(current?.id) {
        val id = current?.id ?: return@LaunchedEffect
        while (view?.id == id && view?.terminal != true) {
            delay(1000L)
            val result = withContext(Dispatchers.IO) { MozillaService.signInStatus(ctx, id) }
            val latest = result.getOrNull() ?: continue
            view = latest
        }
    }
    LaunchedEffect(current?.step) {
        if (current?.step == "done") {
            delay(500L)
            onAdded()
            onDismiss()
        }
    }

    fun cancelActive() {
        val active = view ?: return
        if (active.terminal) return
        scope.launch(Dispatchers.IO) { MozillaService.signInCancel(ctx, active.id) }
    }

    fun submitStart() {
        if (sending || email.isBlank() || password.isEmpty()) return
        sending = true
        error = ""
        val mail = email.trim()
        val pass = password
        scope.launch {
            val result = withContext(Dispatchers.IO) { MozillaService.signInStart(ctx, mail, pass) }
            sending = false
            password = ""
            result.onSuccess {
                answer = ""
                view = it
            }.onFailure { error = it.message ?: UiText.get(R.string.ui_ne_udalos_nachat_vhod) }
        }
    }

    fun submitAnswerValue(value: String) {
        val active = view ?: return
        if (sending || value.isBlank()) return
        sending = true
        error = ""
        scope.launch {
            val result = withContext(Dispatchers.IO) { MozillaService.signInAnswer(ctx, active.id, value.trim()) }
            sending = false
            result.onSuccess {
                answer = ""
                view = it
            }.onFailure { error = it.message ?: UiText.get(R.string.ui_otvet_ne_prinyat) }
        }
    }

    fun submitAnswer() = submitAnswerValue(answer)

    AlertDialog(
        onDismissRequest = {
            cancelActive()
            onDismiss()
        },
        title = { Text(UiText.get(R.string.ui_vhod_v_akkaunt_guardian), fontWeight = FontWeight.Medium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (current == null) {
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it.trim().take(254) },
                        enabled = !sending,
                        label = { Text("Email") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it.take(256) },
                        enabled = !sending,
                        label = { Text(UiText.get(R.string.ui_parol)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        UiText.get(R.string.ui_akkaunt_guardian_daet_besplatnyy_proxypass_i_oto),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(stepText(current), style = MaterialTheme.typography.bodyMedium)
                    if (current.passwordAccepted) {
                        Text(
                            UiText.get(R.string.ui_parol_prinyat),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (current.step == "need_captcha") {
                        val captcha = remember(current.captcha) { decodeCaptcha(current.captcha) }
                        if (captcha != null) {
                            Image(
                                bitmap = captcha,
                                contentDescription = "CAPTCHA",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxWidth().heightIn(max = 140.dp),
                            )
                        } else {
                            Text(
                                UiText.get(R.string.ui_ne_udalos_pokazat_izobrazhenie_captcha),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    if (current.needsInput) {
                        OutlinedTextField(
                            value = answer,
                            onValueChange = { answer = it.trim().take(256) },
                            enabled = !sending,
                            label = { Text(answerLabel(current.step)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (current.step == "need_totp") KeyboardType.Number else KeyboardType.Text,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    val problem = localizedError(current) ?: error
                    if (problem.isNotBlank()) {
                        Text(
                            problem,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 4,
                        )
                    }
                }
                if (current == null && error.isNotBlank()) {
                    Text(
                        error,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 4,
                    )
                }
            }
        },
        confirmButton = {
            when {
                current == null -> AppPrimaryButton(
                    text = if (sending) UiText.get(R.string.ui_vhod) else UiText.get(R.string.ui_voyti),
                    onClick = { submitStart() },
                    enabled = !sending && email.isNotBlank() && password.isNotEmpty(),
                )
                current.needsInput -> AppPrimaryButton(
                    text = if (sending) UiText.get(R.string.ui_otpravka) else UiText.get(R.string.ui_podtverdit),
                    onClick = { submitAnswer() },
                    enabled = !sending && answer.isNotBlank(),
                )
                current.step == "need_email_link" -> AppPrimaryButton(
                    text = if (sending) UiText.get(R.string.ui_proverka) else UiText.get(R.string.ui_ya_podtverdil),
                    onClick = { submitAnswerValue("continue") },
                    enabled = !sending,
                )
                current.step == "failed" || current.step == "cancelled" -> AppPrimaryButton(
                    text = UiText.get(R.string.ui_povtorit),
                    onClick = {
                        view = null
                        answer = ""
                        error = ""
                    },
                )
            }
        },
        dismissButton = {
            if (current == null || !current.terminal) {
                TextButton(onClick = {
                    cancelActive()
                    onDismiss()
                }) { Text(UiText.get(R.string.ui_otmena)) }
            } else {
                TextButton(onClick = onDismiss) { Text(UiText.get(R.string.ui_zakryt)) }
            }
        },
    )
}

private fun stepText(view: MozillaSignIn): String = when (view.step) {
    "working" -> UiText.get(R.string.ui_proverka_dannyh_i_vhod)
    "need_email_code" -> UiText.get(R.string.ui_vvedite_kod_podtverzhdeniya_iz_pisma)
    "need_totp" -> UiText.get(R.string.ui_vvedite_kod_iz_prilozheniya_autentifikatora)
    "need_unblock_code" -> UiText.get(R.string.ui_vvedite_kod_dostupa_iz_pisma)
    "need_captcha" -> UiText.get(R.string.ui_vvedite_simvoly_s_kartinki)
    "need_email_link" -> UiText.get(R.string.ui_podtverdite_vhod_po_ssylke_iz_pisma)
    "done" -> UiText.get(R.string.ui_akkaunt_dobavlen)
    "failed" -> UiText.get(R.string.ui_ne_udalos_voyti)
    "cancelled" -> UiText.get(R.string.ui_vhod_otmenen)
    else -> view.message.ifBlank { UiText.get(R.string.ui_vhod) }
}

private fun answerLabel(step: String): String = when (step) {
    "need_email_code" -> UiText.get(R.string.ui_kod_iz_pisma)
    "need_totp" -> UiText.get(R.string.ui_kod_autentifikatora)
    "need_unblock_code" -> UiText.get(R.string.ui_kod_dostupa)
    "need_captcha" -> UiText.get(R.string.ui_simvoly_s_kartinki)
    else -> UiText.get(R.string.ui_otvet)
}

private fun localizedError(view: MozillaSignIn): String? {
    val code = view.errorCode
    if (code.isNotBlank()) {
        return when (code) {
            "no_account" -> UiText.get(R.string.ui_akkaunt_s_takim_email_ne_nayden)
            "wrong_password" -> UiText.get(R.string.ui_nevernyy_parol)
            "no_password" -> UiText.get(R.string.ui_akkaunt_ispolzuet_vhod_cherez_google_ili_apple)
            "too_many_attempts" -> UiText.get(R.string.ui_slishkom_mnogo_popytok_povtorite_pozzhe)
            "unblock_code_rejected" -> UiText.get(R.string.ui_kod_dostupa_ne_podoshel)
            "wrong_code" -> UiText.get(R.string.ui_nevernyy_kod_iz_pisma)
            "wrong_totp" -> UiText.get(R.string.ui_nevernyy_kod_autentifikatora)
            "too_many_codes" -> UiText.get(R.string.ui_slishkom_mnogo_nevernyh_kodov_nachnite_zanovo)
            "timed_out" -> UiText.get(R.string.ui_vremya_ozhidaniya_isteklo)
            "network" -> UiText.get(R.string.ui_net_svyazi_s_serverom)
            "dns" -> UiText.get(R.string.ui_ne_udalos_razreshit_adres_servera)
            "blocked" -> UiText.get(R.string.ui_proverka_fastly_otklonila_vhod)
            "token_blocked" -> UiText.get(R.string.ui_finalnyy_zapros_tokena_otklonen)
            else -> view.error.takeIf { it.isNotBlank() }
        }
    }
    return view.error.takeIf { it.isNotBlank() }
}

private fun decodeCaptcha(data: String): ImageBitmap? {
    if (!data.startsWith("data:image/")) return null
    val comma = data.indexOf(',')
    if (comma < 0) return null
    val bytes = runCatching { Base64.decode(data.substring(comma + 1), Base64.DEFAULT) }.getOrNull() ?: return null
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    return bitmap.asImageBitmap()
}
