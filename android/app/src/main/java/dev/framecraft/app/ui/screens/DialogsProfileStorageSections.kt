package dev.framecraft.app.ui.screens
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import dev.framecraft.app.ui.theme.AppShapes
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.framecraft.app.AppViewModel
import dev.framecraft.app.carrier.NativeCarrierRegistry
import dev.framecraft.app.BuildConfig
import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.ProfileCompat
import dev.framecraft.app.data.compatibleWithMode
import dev.framecraft.app.ui.components.ProtocolChip
import dev.framecraft.app.ui.components.QrCodeDialog
import dev.framecraft.app.ui.components.BlurBehindWindow
import dev.framecraft.app.ui.components.dialogEnter
import dev.framecraft.app.ui.components.glassPanelColor
import dev.framecraft.app.ui.components.SegmentedModeSwitch
import dev.framecraft.app.ui.components.SwitchOption
import dev.framecraft.app.ui.theme.FrameCraftColors

@Composable
internal fun ProfileS3Section(p: Profile, onChange: (Profile) -> Unit) {
    Text(UiText.get(R.string.ui_s3_parametry), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
    OutlinedTextField(p.s3.endpoint, { onChange(p.copy(s3 = p.s3.copy(endpoint = it.trim()))) }, label = { Text("Endpoint (https://storage.yandexcloud.net)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(p.s3.region, { onChange(p.copy(s3 = p.s3.copy(region = it.trim()))) }, label = { Text("Region") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedTextField(p.s3.bucket, { onChange(p.copy(s3 = p.s3.copy(bucket = it.trim()))) }, label = { Text("Bucket") }, singleLine = true, modifier = Modifier.weight(1f))
    }
    OutlinedTextField(p.s3.prefix, { onChange(p.copy(s3 = p.s3.copy(prefix = it.trim()))) }, label = { Text("Prefix") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(p.s3.accessKey, { onChange(p.copy(s3 = p.s3.copy(accessKey = it.trim()))) }, label = { Text("Access Key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(p.s3.secretKey, { onChange(p.copy(s3 = p.s3.copy(secretKey = it.trim()))) }, label = { Text("Secret Key") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
}

@Composable
internal fun ProfileRoomSection(p: Profile, onChange: (Profile) -> Unit) {
    Text(UiText.get(R.string.ui_room_websocket_kanal), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
    OutlinedTextField(p.room.url, { onChange(p.copy(room = p.room.copy(url = it.trim()))) }, label = { Text("Room / WebSocket URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(p.room.token, { onChange(p.copy(room = p.room.copy(token = it.trim()))) }, label = { Text("Room token") }, singleLine = true, modifier = Modifier.fillMaxWidth())
}

@Composable
internal fun ProfileNetworkSection(p: Profile, onChange: (Profile) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            p.workers.toString(),
            { onChange(p.copy(workers = it.toIntOrNull()?.coerceIn(1, 32) ?: 9)) },
            label = { Text(UiText.get(R.string.ui_vorkery)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            p.mtu.toString(),
            { onChange(p.copy(mtu = it.toIntOrNull()?.coerceIn(576, 1500) ?: 1280)) },
            label = { Text("MTU") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
    }
    OutlinedTextField(
        p.dns.joinToString(","),
        { onChange(p.copy(dns = it.split(",").map(String::trim).filter(String::isNotEmpty))) },
        label = { Text(UiText.get(R.string.ui_dns_cherez_zapyatuyu)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}
