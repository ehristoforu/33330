package dev.framecraft.app.ui.screens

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
            }.onFailure { error = it.message ?: "не удалось начать вход" }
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
            }.onFailure { error = it.message ?: "ответ не принят" }
        }
    }

    fun submitAnswer() = submitAnswerValue(answer)

    AlertDialog(
        onDismissRequest = {
            cancelActive()
            onDismiss()
        },
        title = { Text("Вход в аккаунт Guardian", fontWeight = FontWeight.Medium) },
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
                        label = { Text("Пароль") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Аккаунт Guardian используется для получения бесплатного ProxyPass и показа квоты.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(stepText(current), style = MaterialTheme.typography.bodyMedium)
                    if (current.passwordAccepted) {
                        Text(
                            "Пароль принят",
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
                                "Не удалось показать изображение CAPTCHA",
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
                    text = if (sending) "Вход…" else "Войти",
                    onClick = { submitStart() },
                    enabled = !sending && email.isNotBlank() && password.isNotEmpty(),
                )
                current.needsInput -> AppPrimaryButton(
                    text = if (sending) "Отправка…" else "Подтвердить",
                    onClick = { submitAnswer() },
                    enabled = !sending && answer.isNotBlank(),
                )
                current.step == "need_email_link" -> AppPrimaryButton(
                    text = if (sending) "Проверка…" else "Я подтвердил",
                    onClick = { submitAnswerValue("continue") },
                    enabled = !sending,
                )
                current.step == "failed" || current.step == "cancelled" -> AppPrimaryButton(
                    text = "Повторить",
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
                }) { Text("Отмена") }
            } else {
                TextButton(onClick = onDismiss) { Text("Закрыть") }
            }
        },
    )
}

private fun stepText(view: MozillaSignIn): String = when (view.step) {
    "working" -> "Проверка данных и вход…"
    "need_email_code" -> "Введите код подтверждения из письма"
    "need_totp" -> "Введите код из приложения-аутентификатора"
    "need_unblock_code" -> "Введите код разблокировки из письма"
    "need_captcha" -> "Введите символы с картинки"
    "need_email_link" -> "Подтвердите вход по ссылке из письма"
    "done" -> "Аккаунт добавлен"
    "failed" -> "Не удалось войти"
    "cancelled" -> "Вход отменён"
    else -> view.message.ifBlank { "Вход…" }
}

private fun answerLabel(step: String): String = when (step) {
    "need_email_code" -> "Код из письма"
    "need_totp" -> "Код аутентификатора"
    "need_unblock_code" -> "Код разблокировки"
    "need_captcha" -> "Символы с картинки"
    else -> "Ответ"
}

private fun localizedError(view: MozillaSignIn): String? {
    val code = view.errorCode
    if (code.isNotBlank()) {
        return when (code) {
            "no_account" -> "Аккаунт с таким email не найден"
            "wrong_password" -> "Неверный пароль"
            "no_password" -> "Аккаунт использует вход через Google или Apple"
            "too_many_attempts" -> "Слишком много попыток, повторите позже"
            "unblock_code_rejected" -> "Код разблокировки не подошёл"
            "wrong_code" -> "Неверный код из письма"
            "wrong_totp" -> "Неверный код аутентификатора"
            "too_many_codes" -> "Слишком много неверных кодов, начните заново"
            "timed_out" -> "Время ожидания истекло"
            "network" -> "Нет связи с сервером"
            "dns" -> "Не удалось разрешить адрес сервера"
            "blocked" -> "Проверка Fastly отклонила вход"
            "token_blocked" -> "Финальный запрос токена отклонён"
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
