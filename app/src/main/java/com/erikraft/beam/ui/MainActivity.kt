package com.erikraft.beam.ui
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.erikraft.beam.R
import com.erikraft.beam.core.model.*
import com.erikraft.beam.core.session.SessionPayload
import com.erikraft.beam.transport.nfc.NfcReader
import com.erikraft.beam.transport.qr.QrManager
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val shared = extractSharedUris(intent)
        setContent {
            BeamTheme {
                val vm: BeamViewModel = viewModel()
                LaunchedEffect(Unit) {
                    if (shared.isNotEmpty()) { vm.addFiles(shared); vm.openMode(BeamMode.UNIVERSAL); vm.go(Screen.SEND) }
                }
                BeamApp(vm, this)
            }
        }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent) }
    private fun extractSharedUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> (
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                ) ?: emptyList()
            else -> emptyList()
        }
    }
}

fun requiredPermissions(): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_SCAN); add(Manifest.permission.BLUETOOTH_CONNECT) }
    if (Build.VERSION.SDK_INT >= 33) { add(Manifest.permission.NEARBY_WIFI_DEVICES); add(Manifest.permission.POST_NOTIFICATIONS) }
    if (Build.VERSION.SDK_INT <= 32) add(Manifest.permission.ACCESS_FINE_LOCATION)
    if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
}.toTypedArray()

@Composable fun BeamBackground(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
        listOf(Color(0xFF020A14), BeamColors.Navy, Color(0xFF0A3D63), Color(0xFF04121F))))) {
        // brilho clássico ICS no topo
        Box(Modifier.fillMaxWidth().height(220.dp).background(Brush.radialGradient(
            listOf(BeamColors.Cyan.copy(alpha = 0.35f), Color.Transparent))))
        content()
    }
}
@Composable fun ClassicButton(text: String, icon: ImageVector? = null, enabled: Boolean = true,
                            danger: Boolean = false, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().height(54.dp),
        shape = RoundedCornerShape(4.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (danger) Color(0xFF7A241B) else BeamColors.Blue,
            contentColor = Color.White, disabledContainerColor = Color(0xFF17384F))) {
        if (icon != null) { Icon(icon, null); Spacer(Modifier.width(8.dp)) }
        Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}
@Composable fun ClassicCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null,
                          content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    var m = modifier.fillMaxWidth().clip(shape)
        .background(Brush.verticalGradient(listOf(Color(0xFF0D3A5C), Color(0xFF062238))))
        .border(1.dp, BeamColors.Cyan.copy(alpha = 0.55f), shape)
    if (onClick != null) m = m.clickable { onClick() }
    Column(m.padding(16.dp), content = content)
}
@Composable fun ScreenTitle(title: String, subtitle: String = "") {
    Text(title, color = BeamColors.Ice, fontSize = 26.sp, fontWeight = FontWeight.Light)
    if (subtitle.isNotEmpty()) Text(subtitle, color = BeamColors.Muted, fontSize = 14.sp)
    Spacer(Modifier.height(4.dp))
    Box(Modifier.fillMaxWidth().height(2.dp).background(Brush.horizontalGradient(
        listOf(BeamColors.Cyan, Color.Transparent))))
    Spacer(Modifier.height(14.dp))
}
@Composable fun ModeLogo(mode: BeamMode, height: Int = 64) {
    when (mode) {
        BeamMode.NFC_BEAM -> Image(painterResource(R.drawable.ic_android_beam), "Android Beam",
            Modifier.size(height.dp))
        BeamMode.S_BEAM -> Image(painterResource(R.drawable.logo_samsung), "Samsung",
            Modifier.height(height.dp).width((height * 2.6).dp), contentScale = ContentScale.Fit)
        BeamMode.UNIVERSAL -> Icon(Icons.Filled.QrCode2, "Universal Beam",
            Modifier.size(height.dp), tint = BeamColors.Cyan)
    }
}

@Composable fun BeamApp(vm: BeamViewModel, activity: ComponentActivity) {
    val screen by vm.screen.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val confirm by vm.confirmRequest.collectAsStateWithLifecycle()
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()) { vm.refreshCaps() }
    LaunchedEffect(Unit) { permLauncher.launch(requiredPermissions()) }
    BeamBackground {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(18.dp)) {
            if (screen != Screen.SPLASH) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.ic_android_beam), null, Modifier.size(34.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("ErikrafT Beam", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("Toque para compartilhar", color = BeamColors.Muted, fontSize = 12.sp)
                    }
                    IconButton(onClick = { vm.go(Screen.HISTORY) }) {
                        Icon(Icons.Filled.History, "Histórico", tint = BeamColors.Ice) }
                    IconButton(onClick = { vm.go(Screen.SETTINGS) }) {
                        Icon(Icons.Filled.Settings, "Configurações", tint = BeamColors.Ice) }
                    IconButton(onClick = { vm.go(Screen.HOME) }) {
                        Icon(Icons.Filled.Home, "Início", tint = BeamColors.Ice) }
                }
                Spacer(Modifier.height(10.dp))
            }
            Box(Modifier.weight(1f)) {
                when (screen) {
                    Screen.SPLASH -> SplashScreen(vm)
                    Screen.HOME -> HomeScreen(vm)
                    Screen.MODE -> ModeScreen(vm)
                    Screen.SEND -> SendScreen(vm)
                    Screen.RECEIVE -> ReceiveScreen(vm)
                    Screen.PEERS -> PeersScreen(vm)
                    Screen.QR_SCAN -> QrScanScreen(vm)
                    Screen.NFC_WAIT -> NfcWaitScreen(vm, activity)
                    Screen.TRANSFER -> TransferScreen(vm)
                    Screen.DONE -> DoneScreen(vm)
                    Screen.HISTORY -> HistoryScreen(vm)
                    Screen.SETTINGS -> SettingsScreen(vm)
                    Screen.ABOUT -> AboutScreen(vm)
                }
            }
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                ClassicCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.ErrorOutline, null, tint = BeamColors.Danger)
                        Spacer(Modifier.width(8.dp))
                        Text(error!!, color = Color.White, modifier = Modifier.weight(1f))
                        IconButton(onClick = { vm.error.value = null }) {
                            Icon(Icons.Filled.Close, "Fechar", tint = BeamColors.Ice) }
                    }
                }
            }
        }
    }
    if (confirm != null) {
        val req = confirm!!
        AlertDialog(onDismissRequest = { vm.answerConfirm(false) },
            containerColor = BeamColors.Navy, titleContentColor = BeamColors.Ice, textContentColor = Color.White,
            title = { Text("Receber de ${req.senderName}?") },
            text = { Column {
                req.files.forEach { Text("• ${it.name} (${formatBytes(it.size)})") }
                Spacer(Modifier.height(8.dp))
                Text("Total: ${formatBytes(req.files.sumOf { it.size })}. " +
                    "Os arquivos só são aceitos com a sua confirmação e conferência SHA-256.",
                    color = BeamColors.Muted)
            } },
            confirmButton = { Button(onClick = { vm.answerConfirm(true) }) { Text("Aceitar") } },
            dismissButton = { OutlinedButton(onClick = { vm.answerConfirm(false) }) { Text("Recusar") } })
    }
}

@Composable fun SplashScreen(vm: BeamViewModel) {
    LaunchedEffect(Unit) { delay(1600); if (vm.screen.value == Screen.SPLASH) vm.go(Screen.HOME) }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        NfcWaves(animate = true)
        Spacer(Modifier.height(18.dp))
        Image(painterResource(R.drawable.ic_android_beam), "Android Beam", Modifier.size(150.dp))
        Text("ErikrafT Beam", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Light)
        Text("Android Beam • Samsung S Beam • Universal", color = BeamColors.Ice)
        Spacer(Modifier.height(10.dp))
        Image(painterResource(R.drawable.logo_samsung), "Samsung",
            Modifier.height(34.dp).width(110.dp), contentScale = ContentScale.Fit)
    }
}

@Composable fun NfcWaves(animate: Boolean) {
    val transition = rememberInfiniteTransition(label = "nfc")
    val scale by transition.animateFloat(0.7f, 1.25f, infiniteRepeatable(
        tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "wave")
    val alpha by transition.animateFloat(0.9f, 0.05f, infiniteRepeatable(
        tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "fade")
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(150.dp)) {
        listOf(0.55f, 0.8f, 1f).forEach { factor ->
            Box(Modifier.size((130 * factor).dp)
                .scale(if (animate) scale else 1f)
                .alpha(if (animate) alpha else 0.5f)
                .border(2.dp, BeamColors.Cyan, CircleShape))
        }
        Icon(Icons.Filled.Nfc, null, Modifier.size(52.dp), tint = BeamColors.Ice)
    }
}

@Composable fun HomeScreen(vm: BeamViewModel) {
    val caps by vm.caps.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refreshCaps() }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ScreenTitle("Compartilhar por aproximação",
            "A experiência clássica do Android Beam e do Samsung S Beam, em aparelhos modernos.") }
        item { ModeCard(vm, BeamMode.NFC_BEAM, caps.hasNfc && caps.nfcEnabled && caps.hasBluetooth,
            if (!caps.hasNfc) "Este aparelho não tem NFC — use o Universal Beam."
            else if (!caps.nfcEnabled) "NFC desligado nas configurações do Android."
            else "Encoste os aparelhos: NFC troca a sessão, Bluetooth transfere.") }
        item { ModeCard(vm, BeamMode.S_BEAM, caps.hasNfc && caps.nfcEnabled && caps.hasWifiDirect,
            if (!caps.hasNfc) "Este aparelho não tem NFC — use o Universal Beam."
            else if (!caps.hasWifiDirect) "Wi-Fi Direct não suportado neste aparelho/ROM."
            else "Encoste os aparelhos: NFC troca a sessão, Wi-Fi Direct transfere rápido.") }
        item { ModeCard(vm, BeamMode.UNIVERSAL, caps.hasBluetooth || caps.hasWifiDirect,
            "Sem NFC: QR Code + Wi-Fi Direct ou Bluetooth. Funciona no Redmi 9C e similares.") }
        item { ClassicCard {
            Text("Capacidades deste aparelho", color = BeamColors.Ice, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            CapabilityRow("NFC", caps.hasNfc, if (caps.nfcEnabled) "ligado" else "desligado/ausente")
            CapabilityRow("HCE (emulação de cartão)", caps.hasHce, if (caps.hasHce) "suportado" else "não suportado")
            CapabilityRow("Bluetooth", caps.hasBluetooth, if (caps.bluetoothEnabled) "ligado" else "desligado/ausente")
            CapabilityRow("Wi-Fi Direct", caps.hasWifiDirect, if (caps.wifiEnabled) "Wi-Fi ligado" else "Wi-Fi desligado")
            CapabilityRow("Câmera (QR Code)", caps.hasCamera, "")
            val best = caps.best()
            if (best != null) Text("Transporte recomendado: ${best.label}", color = BeamColors.BeamGreen)
        } }
        item { ClassicButton("Sobre o ErikrafT Beam", Icons.Filled.Info) { vm.go(Screen.ABOUT) } }
    }
}
@Composable fun CapabilityRow(name: String, ok: Boolean, detail: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Cancel, null,
            tint = if (ok) BeamColors.BeamGreen else BeamColors.Danger, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(name, color = Color.White, modifier = Modifier.weight(1f))
        Text(detail, color = BeamColors.Muted, fontSize = 13.sp)
    }
}
@Composable fun ModeCard(vm: BeamViewModel, mode: BeamMode, enabled: Boolean, description: String) {
    ClassicCard(onClick = { vm.openMode(mode) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(120.dp), contentAlignment = Alignment.Center) { ModeLogo(mode, 58) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(mode.label, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text(mode.subtitle, color = BeamColors.Cyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(description, color = BeamColors.Muted, fontSize = 13.sp)
            }
            Icon(Icons.Filled.ChevronRight, null, tint = BeamColors.Ice)
        }
        if (!enabled) Text("Indisponível neste aparelho — toque para ver a alternativa.",
            color = BeamColors.Danger, fontSize = 12.sp)
    }
}

@Composable fun ModeScreen(vm: BeamViewModel) {
    val mode by vm.mode.collectAsStateWithLifecycle()
    val caps by vm.caps.collectAsStateWithLifecycle()
    val transport by vm.transport.collectAsStateWithLifecycle()
    Column(Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ScreenTitle(mode.label, mode.subtitle)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { ModeLogo(mode, 90) }
        Text(when (mode) {
            BeamMode.NFC_BEAM -> "Como no Android Beam original: quem recebe abre o app e encosta o aparelho; " +
                "o NFC (HCE + Reader Mode) troca o token temporário da sessão e o Bluetooth RFCOMM transfere, cifrado."
            BeamMode.S_BEAM -> "Como no Samsung S Beam: o NFC troca o token da sessão e o Wi-Fi Direct " +
                "transfere em alta velocidade, cifrado. O logo é o da Samsung, como nos seus projetos."
            BeamMode.UNIVERSAL -> "Para aparelhos sem NFC: quem recebe mostra um QR Code com o token temporário; " +
                "quem envia escaneia e a transferência vai por Wi-Fi Direct ou Bluetooth, cifrada e offline."
        }, color = BeamColors.Muted)
        if (mode != BeamMode.UNIVERSAL && !caps.hasNfc) ClassicCard {
            Text("Este aparelho não tem NFC.", color = BeamColors.Danger, fontWeight = FontWeight.Bold)
            Text("A modalidade ${mode.label} exige NFC físico. Use o Universal Beam — mesmo protocolo, " +
                "mesma criptografia, com QR Code no lugar da aproximação.", color = Color.White)
            Spacer(Modifier.height(10.dp))
            ClassicButton("Usar Universal Beam", Icons.Filled.QrCode2) { vm.openMode(BeamMode.UNIVERSAL) }
        }
        if (mode == BeamMode.UNIVERSAL) {
            Text("Transporte", color = BeamColors.Ice, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(TransportKind.QR_WIFI_DIRECT, TransportKind.QR_BLUETOOTH).forEach { t ->
                    val available = if (t == TransportKind.QR_WIFI_DIRECT)
                        caps.hasWifiDirect && caps.wifiEnabled else caps.hasBluetooth && caps.bluetoothEnabled
                    FilterChip(selected = transport == t, enabled = available,
                        onClick = { vm.transport.value = t },
                        label = { Text(if (t == TransportKind.QR_WIFI_DIRECT) "Wi-Fi Direct (rápido)" else "Bluetooth") })
                }
            }
            Text("Os dois aparelhos precisam escolher o mesmo transporte.", color = BeamColors.Muted, fontSize = 13.sp)
        }
        ClassicButton("Enviar arquivos", Icons.Filled.Upload) { vm.go(Screen.SEND) }
        ClassicButton("Receber arquivos", Icons.Filled.Download) { vm.startReceive() }
    }
}

@Composable fun SendScreen(vm: BeamViewModel) {
    val mode by vm.mode.collectAsStateWithLifecycle()
    val picked by vm.picked.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val caps by vm.caps.collectAsStateWithLifecycle()
    var manual by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()) { vm.addFiles(it) }
    Column(Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("Enviar — ${mode.label}", "Selecione os arquivos e depois conecte ao destinatário.")
        ClassicButton("Selecionar arquivos", Icons.Filled.FolderOpen) { picker.launch(arrayOf("*/*")) }
        if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(color = BeamColors.Cyan, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp)); Text(status, color = BeamColors.Muted)
        } else if (status.isNotEmpty()) Text(status, color = BeamColors.Muted)
        picked.forEach { p ->
            ClassicCard { Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(fileIcon(p.file.mimeType), null, tint = BeamColors.Cyan)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.file.name, color = Color.White, fontWeight = FontWeight.Bold)
                    Text("${formatBytes(p.file.size)} • SHA-256 ${p.file.sha256.take(12)}…",
                        color = BeamColors.Muted, fontSize = 12.sp)
                }
                IconButton(onClick = { vm.removeFile(p.uri) }) {
                    Icon(Icons.Filled.Close, "Remover", tint = BeamColors.Ice) }
            } }
        }
        if (picked.isNotEmpty()) {
            Text("Total: ${formatBytes(picked.sumOf { it.file.size })} em ${picked.size} arquivo(s)",
                color = BeamColors.Ice)
            when {
                mode != BeamMode.UNIVERSAL && caps.hasNfc && caps.nfcEnabled ->
                    ClassicButton("Encostar no outro aparelho (NFC)", Icons.Filled.Nfc) { vm.go(Screen.NFC_WAIT) }
                mode != BeamMode.UNIVERSAL ->
                    ClassicCard { Text("Sem NFC neste aparelho: volte e use o Universal Beam (QR Code).",
                        color = BeamColors.Danger) }
                else -> ClassicButton("Escanear QR Code do destinatário", Icons.Filled.QrCodeScanner) {
                    vm.go(Screen.QR_SCAN) }
            }
            if (mode == BeamMode.UNIVERSAL) {
                OutlinedTextField(manual, { manual = it }, Modifier.fillMaxWidth(),
                    label = { Text("Ou cole o link de sessão (erikraft-beam://…)") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedLabelColor = BeamColors.Cyan, unfocusedLabelColor = BeamColors.Muted))
                ClassicButton("Usar link de sessão", Icons.Filled.Link, enabled = manual.isNotBlank()) {
                    vm.onManualSession(manual) }
            }
        }
    }
}
fun fileIcon(mime: String): ImageVector = when {
    mime.startsWith("image/") -> Icons.Filled.Image
    mime.startsWith("video/") -> Icons.Filled.Movie
    mime.startsWith("audio/") -> Icons.Filled.MusicNote
    mime == "application/pdf" -> Icons.Filled.PictureAsPdf
    mime.contains("zip") || mime.contains("compressed") -> Icons.Filled.FolderZip
    mime == "application/vnd.android.package-archive" -> Icons.Filled.Android
    else -> Icons.Filled.InsertDriveFile
}

@Composable fun ReceiveScreen(vm: BeamViewModel) {
    val mode by vm.mode.collectAsStateWithLifecycle()
    val session by vm.mySession.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("Receber — ${mode.label}", status)
        if (mode != BeamMode.UNIVERSAL) {
            NfcWaves(animate = settings.animations)
            ModeLogo(mode, 70)
            Text("Toque para compartilhar", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Light)
            Text("Mantenha esta tela aberta e encoste o aparelho de quem vai enviar. " +
                "A sessão expira em 5 minutos.", color = BeamColors.Muted, textAlign = TextAlign.Center)
        }
        session?.let { s ->
            val qr = remember(s.encode()) { QrManager.generate(s.encode()) }
            ClassicCard {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(qr.asImageBitmap(), "QR Code da sessão", Modifier.size(240.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("Código de pareamento: ${s.pairingCode}", color = BeamColors.Ice,
                        fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("Transporte: ${s.transport.label} • expira em 5 minutos • uso único",
                        color = BeamColors.Muted, fontSize = 12.sp)
                }
            }
        }
        ClassicButton("Cancelar recebimento", Icons.Filled.Close, danger = true) { vm.cancelTransfer() }
    }
}

@Composable fun PeersScreen(vm: BeamViewModel) {
    val peers by vm.peers.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val remote by vm.remoteSession.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("Escolha o destinatário",
            remote?.let { "Sessão de ${it.deviceName} • código ${it.pairingCode} • ${it.transport.label}" } ?: status)
        Text(status, color = BeamColors.Muted)
        if (peers.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(color = BeamColors.Cyan, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text("Nenhum aparelho encontrado ainda. Confira se o outro está na tela Receber, " +
                "com Bluetooth/Wi-Fi ligados e visível.", color = BeamColors.Muted)
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(peers) { peer ->
                ClassicCard(onClick = { vm.connectAndSend(peer) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (peer.kind.contains("Wi-Fi")) Icons.Filled.Wifi else Icons.Filled.Bluetooth,
                            null, tint = BeamColors.Cyan)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(peer.name, color = Color.White, fontWeight = FontWeight.Bold)
                            Text("${peer.kind} • ${peer.address}", color = BeamColors.Muted, fontSize = 12.sp)
                        }
                        Icon(Icons.Filled.ChevronRight, null, tint = BeamColors.Ice)
                    }
                }
            }
        }
        ClassicButton("Procurar novamente", Icons.Filled.Refresh) { vm.discoverPeers() }
    }
}

@Composable fun NfcWaitScreen(vm: BeamViewModel, activity: ComponentActivity) {
    val mode by vm.mode.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    DisposableEffect(Unit) {
        NfcReader.enable(activity,
            onPayload = { payload -> activity.runOnUiThread { vm.onRemoteSession(payload) } },
            onError = { message -> activity.runOnUiThread { vm.error.value = message } })
        onDispose { NfcReader.disable(activity) }
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        ScreenTitle("Aproxime os aparelhos", mode.label)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Smartphone, null, Modifier.size(72.dp), tint = BeamColors.Ice)
            NfcWaves(animate = settings.animations)
            Icon(Icons.Filled.Smartphone, null, Modifier.size(72.dp), tint = BeamColors.Cyan)
        }
        ModeLogo(mode, 64)
        Text("Toque para compartilhar", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Light)
        Text("O outro aparelho precisa estar na tela Receber do ErikrafT Beam.",
            color = BeamColors.Muted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(18.dp))
        ClassicButton("Cancelar", Icons.Filled.Close, danger = true) { vm.go(Screen.SEND) }
    }
}

@Composable fun QrScanScreen(vm: BeamViewModel) {
    val context = LocalContext.current
    var hasCamera by remember { mutableStateOf(
        androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasCamera = it; if (!it) vm.error.value = "Permissão de câmera negada. Cole o link de sessão na tela Enviar."
    }
    LaunchedEffect(Unit) { if (!hasCamera) launcher.launch(Manifest.permission.CAMERA) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("Escanear QR Code", "Aponte para o QR Code na tela Receber do outro aparelho.")
        if (hasCamera) {
            Box(Modifier.fillMaxWidth().height(420.dp).clip(RoundedCornerShape(6.dp))
                .border(2.dp, BeamColors.Cyan, RoundedCornerShape(6.dp))) {
                AndroidView(factory = { ctx ->
                    val preview = androidx.camera.view.PreviewView(ctx)
                    val providerFuture = androidx.camera.lifecycle.ProcessCameraProvider.getInstance(ctx)
                    providerFuture.addListener({
                        val provider = providerFuture.get()
                        val previewUseCase = androidx.camera.core.Preview.Builder().build()
                            .also { it.surfaceProvider = preview.surfaceProvider }
                        val scanner = com.google.mlkit.vision.barcode.BarcodeScanning.getClient(
                            com.google.mlkit.vision.barcode.BarcodeScannerOptions.Builder()
                                .setBarcodeFormats(com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE)
                                .build())
                        val analysis = androidx.camera.core.ImageAnalysis.Builder()
                            .setBackpressureStrategy(androidx.camera.core.ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                        analysis.setAnalyzer(java.util.concurrent.Executors.newSingleThreadExecutor()) { imageProxy ->
                            val mediaImage = imageProxy.image
                            if (mediaImage == null) { imageProxy.close(); return@setAnalyzer }
                            val image = com.google.mlkit.vision.common.InputImage.fromMediaImage(
                                mediaImage, imageProxy.imageInfo.rotationDegrees)
                            scanner.process(image)
                                .addOnSuccessListener { barcodes ->
                                    barcodes.firstNotNullOfOrNull { it.rawValue }?.let { raw ->
                                        val payload = SessionPayload.decode(raw)
                                        if (payload != null) {
                                            (ctx as? ComponentActivity)?.runOnUiThread { vm.onRemoteSession(payload) }
                                        }
                                    }
                                }
                                .addOnCompleteListener { imageProxy.close() }
                        }
                        runCatching {
                            provider.unbindAll()
                            provider.bindToLifecycle(ctx as ComponentActivity,
                                androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA,
                                previewUseCase, analysis)
                        }.onFailure { vm.error.value = "Não foi possível abrir a câmera: ${it.message}" }
                    }, androidx.core.content.ContextCompat.getMainExecutor(ctx))
                    preview
                }, modifier = Modifier.fillMaxSize())
            }
        } else Text("Aguardando permissão de câmera…", color = BeamColors.Muted)
        ClassicButton("Voltar", Icons.Filled.ArrowBack) { vm.go(Screen.SEND) }
    }
}

@Composable fun TransferScreen(vm: BeamViewModel) {
    val progress by vm.progress.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    Column(Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ScreenTitle(progress.state.ifBlank { "Transferindo" }, status)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { NfcWaves(animate = true) }
        ClassicCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.InsertDriveFile, null, tint = BeamColors.Cyan)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(progress.fileName.ifBlank { "Aguardando…" }, color = Color.White,
                        fontWeight = FontWeight.Bold)
                    Text("Arquivo ${if (progress.fileCount == 0) 0 else progress.fileIndex + 1} de ${progress.fileCount}",
                        color = BeamColors.Muted, fontSize = 12.sp)
                }
                Text("${(progress.fraction * 100).toInt()}%", color = BeamColors.Ice,
                    fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(progress = { progress.fraction }, Modifier.fillMaxWidth().height(10.dp),
                color = BeamColors.Cyan, trackColor = Color(0xFF123A57))
            Spacer(Modifier.height(10.dp))
            Text("${formatBytes(progress.bytesDone)} de ${formatBytes(progress.bytesTotal)}",
                color = Color.White)
            Text("Velocidade: ${formatSpeed(progress.bytesPerSecond)}" +
                if (progress.etaSeconds >= 0) " • restam ~${progress.etaSeconds}s" else "",
                color = BeamColors.Muted)
            Text("Cifrado com AES-256-GCM • integridade SHA-256", color = BeamColors.Muted, fontSize = 12.sp)
        }
        ClassicButton("Cancelar transferência", Icons.Filled.Close, danger = true) { vm.cancelTransfer() }
    }
}

@Composable fun DoneScreen(vm: BeamViewModel) {
    val result by vm.resultText.collectAsStateWithLifecycle()
    Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.height(30.dp))
        Icon(Icons.Filled.CheckCircle, null, Modifier.size(96.dp), tint = BeamColors.BeamGreen)
        Text("Concluído", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Light)
        ClassicCard { Text(result, color = Color.White) }
        ClassicButton("Voltar ao início", Icons.Filled.Home) { vm.go(Screen.HOME) }
        ClassicButton("Ver histórico", Icons.Filled.History) { vm.go(Screen.HISTORY) }
    }
}

@Composable fun HistoryScreen(vm: BeamViewModel) {
    val history by vm.history.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("Histórico", "Transferências registradas neste aparelho (Room).")
        if (history.isEmpty()) Text("Nenhuma transferência ainda.", color = BeamColors.Muted)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(history) { entry ->
                ClassicCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (entry.success) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline, null,
                            tint = if (entry.success) BeamColors.BeamGreen else BeamColors.Danger)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${entry.direction} • ${entry.peerName}", color = Color.White,
                                fontWeight = FontWeight.Bold)
                            Text("${entry.mode} • ${entry.transport} • ${formatBytes(entry.totalBytes)}",
                                color = BeamColors.Muted, fontSize = 12.sp)
                            Text(entry.fileNames, color = BeamColors.Muted, fontSize = 12.sp)
                            Text(SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR"))
                                .format(Date(entry.timestamp)), color = BeamColors.Muted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        if (history.isNotEmpty()) ClassicButton("Limpar histórico", Icons.Filled.Delete, danger = true) {
            vm.clearHistory() }
    }
}

@Composable fun SettingsScreen(vm: BeamViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val caps by vm.caps.collectAsStateWithLifecycle()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("Configurações", "Guardadas neste aparelho (DataStore). Nada sai daqui.")
        ClassicCard {
            SettingSwitch("Modo automático", "Escolhe o melhor transporte disponível", settings.autoMode) {
                vm.updateSettings { s -> s.copy(autoMode = it) } }
            SettingSwitch("Sons", "Beep ao concluir a transferência", settings.sounds) {
                vm.updateSettings { s -> s.copy(sounds = it) } }
            SettingSwitch("Animações", "Ondas NFC clássicas nas telas de aproximação", settings.animations) {
                vm.updateSettings { s -> s.copy(animations = it) } }
            SettingSwitch("Confirmar antes de receber", "Nunca aceitar arquivos automaticamente",
                settings.confirmBeforeReceive) { vm.updateSettings { s -> s.copy(confirmBeforeReceive = it) } }
            SettingSwitch("Guardar histórico", "Registrar transferências no aparelho", settings.keepHistory) {
                vm.updateSettings { s -> s.copy(keepHistory = it) } }
        }
        ClassicCard {
            Text("Nome deste aparelho", color = BeamColors.Ice, fontWeight = FontWeight.Bold)
            var name by remember(settings.deviceName) { mutableStateOf(settings.deviceName) }
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(),
                placeholder = { Text(vm.deviceName(), color = BeamColors.Muted) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White))
            Spacer(Modifier.height(8.dp))
            ClassicButton("Salvar nome", Icons.Filled.Save) {
                vm.updateSettings { s -> s.copy(deviceName = name.trim().take(48)) } }
            Text("Local de recebimento: Downloads/ErikrafT Beam", color = BeamColors.Muted)
            Text("Privacidade: sem conta, sem servidor, sem internet. O QR/NFC leva só um token temporário de uso único.",
                color = BeamColors.Muted)
        }
        ClassicCard {
            Text("Compatibilidade detectada", color = BeamColors.Ice, fontWeight = FontWeight.Bold)
            CapabilityRow("NFC", caps.hasNfc, if (caps.nfcEnabled) "ligado" else "desligado/ausente")
            CapabilityRow("HCE", caps.hasHce, "")
            CapabilityRow("Bluetooth", caps.hasBluetooth, if (caps.bluetoothEnabled) "ligado" else "desligado")
            CapabilityRow("Wi-Fi Direct", caps.hasWifiDirect, if (caps.wifiEnabled) "Wi-Fi ligado" else "Wi-Fi desligado")
        }
    }
}
@Composable fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold)
            Text(subtitle, color = BeamColors.Muted, fontSize = 12.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White,
                checkedTrackColor = BeamColors.Blue))
    }
}

@Composable fun AboutScreen(vm: BeamViewModel) {
    Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenTitle("Sobre", "ErikrafT Beam 1.0.0")
        Image(painterResource(R.drawable.ic_android_beam), "Android Beam", Modifier.size(110.dp))
        Image(painterResource(R.drawable.logo_samsung), "Samsung",
            Modifier.height(44.dp).width(150.dp), contentScale = ContentScale.Fit)
        Text("Recupera a experiência do Android Beam (Ice Cream Sandwich/Jelly Bean) e do Samsung S Beam " +
            "(TouchWiz, Galaxy S III/S4/Note II) com tecnologia atual: HCE + NFC Reader Mode no lugar do " +
            "NFC Peer-to-Peer removido do Android, Bluetooth RFCOMM, Wi-Fi Direct e QR Code.",
            color = BeamColors.Muted)
        ClassicCard {
            Text("Segurança", color = BeamColors.Ice, fontWeight = FontWeight.Bold)
            Text("Token temporário de uso único (5 min) trocado por NFC/QR; chave derivada com HKDF; " +
                "quadros cifrados com AES-256-GCM; confirmação explícita do destinatário; SHA-256 de cada " +
                "arquivo conferido antes de salvar em Downloads/ErikrafT Beam. Sem root, sem conta, sem " +
                "servidor e sem internet.", color = Color.White)
        }
        ClassicCard {
            Text("Créditos visuais", color = BeamColors.Ice, fontWeight = FontWeight.Bold)
            Text("Logo Android Beam reutilizado do projeto Drop-Android; logo Samsung reutilizado do " +
                "ErikrafT-Multi-tool-App. São referências às tecnologias originais — este não é um " +
                "aplicativo oficial do Google nem da Samsung.", color = Color.White)
        }
        ClassicButton("Voltar", Icons.Filled.ArrowBack) { vm.go(Screen.HOME) }
    }
}
