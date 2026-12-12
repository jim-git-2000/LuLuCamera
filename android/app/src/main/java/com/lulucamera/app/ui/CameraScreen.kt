package com.lulucamera.app.ui

import android.Manifest
import android.app.Activity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lulucamera.app.camera.CameraSession
import com.lulucamera.app.character.CharacterCatalog
import com.lulucamera.app.generation.GenerationStatus
import com.lulucamera.app.model.CharacterId
import com.lulucamera.app.model.TrackState

@Composable
fun CameraScreen(viewModel: CameraViewModel) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val view = LocalView.current
    DisposableEffect(view, state.page) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val previous = controller?.isAppearanceLightStatusBars
        if (state.page == AppPage.PREVIEW) controller?.isAppearanceLightStatusBars = false
        onDispose { if (previous != null) controller?.isAppearanceLightStatusBars = previous }
    }
    val jobs by viewModel.recentJobs.collectAsStateWithLifecycle()
    var showHistory by remember { mutableStateOf(false) }
    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
    }
    LaunchedEffect(state.page) {
        if (state.page == AppPage.CAMERA && !hasPermission) requestPermission.launch(Manifest.permission.CAMERA)
    }
    val history: (() -> Unit)? = if (viewModel.generationConfigured || jobs.isNotEmpty()) {
        { showHistory = true }
    } else null
    BackHandler(enabled = state.page == AppPage.PREVIEW && !showHistory) { viewModel.retake() }
    when {
        state.capture != null -> PhotoPreview(state, viewModel, history)
        hasPermission -> CameraContent(state, viewModel, history)
        else -> PermissionRequired(onRequest = { requestPermission.launch(Manifest.permission.CAMERA) },
            onSettings = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) })
    }
    if (showHistory) AlertDialog(
        onDismissRequest = { showHistory = false }, title = { Text("最近生成记录") },
        text = {
            if (jobs.isEmpty()) Text("还没有生成任务，拍照后可生成高清图")
            else LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(jobs, key = { it.localId }) { job ->
                    val status = when (job.status) {
                        GenerationStatus.COMPLETED -> if (job.resultPath == null) "下载中" else "已完成"
                        GenerationStatus.FAILED -> "未完成，可查看原因"
                        GenerationStatus.CANCELLED -> "已取消"
                        GenerationStatus.EXPIRED -> "已过期"
                        else -> "处理中"
                    }
                    OutlinedButton(onClick = { showHistory = false; viewModel.openGeneration(job) }) {
                        Text(java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
                            .format(java.util.Date(job.createdAtMs)) + " · " + status)
                    }
                }
            }
        }, confirmButton = { Button(onClick = { showHistory = false }) { Text("关闭") } },
    )

}

private val Cocoa = Color(0xFF211A17)
private val Honey = Color(0xFFFFC861)
private val Cream = Color(0xFFFFF8EB)
private val Panel = Color(0xE1231C18)

@Composable
private fun CameraContent(state: CameraUiState, viewModel: CameraViewModel, history: (() -> Unit)?) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val session = remember { CameraSession(context, viewModel::onVisionResult, viewModel::showError) }
    DisposableEffect(session) { onDispose { session.close() } }
    LaunchedEffect(state.frontCamera, lifecycleOwner) {
        session.bind(lifecycleOwner, previewView, state.frontCamera)
    }

    val count = state.tracks.count { it.track.state == TrackState.TRACKED }
    val active = state.tracks.firstOrNull { it.track.trackId == state.selectedTrackId }?.track
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        CharacterOverlay(state, Modifier.fillMaxSize(), viewModel::selectAt)
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                var diagnostics by remember { mutableStateOf(false) }
                Surface(shape = RoundedCornerShape(20.dp), color = Panel,
                    modifier = Modifier.weight(1f, fill = false).wrapContentWidth()) {
                    val status = when {
                        state.frame == null -> "相机启动中…"
                        !state.frame.recognitionReady -> "仅拍原图"
                        diagnostics -> "${state.analysisFps} FPS · ${state.inferenceTimeMs} ms"
                        else -> "已识别 $count 人"
                    }
                    Text(status, Modifier.clickable(enabled = com.lulucamera.app.BuildConfig.DEBUG) {
                        diagnostics = !diagnostics
                    }.padding(horizontal = 14.dp, vertical = 9.dp), color = Cream, fontSize = 14.sp)
                }
                if (history != null) Pill("生成记录", !state.busy, history)
                Pill(if (state.frontCamera) "切到后置" else "切到前置", !state.busy, viewModel::switchCamera)
            }
            state.message?.let { MessageCard(it, viewModel::clearMessage, Modifier.align(Alignment.Center)) }
            Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
                Surface(shape = RoundedCornerShape(24.dp), color = Panel) {
                    Column(Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (active == null || state.waitingForPerson) {
                            val hint = when {
                                state.waitingForPerson -> "暂时看不清人物，请正对镜头"
                                state.frame?.recognitionReady == false -> "人物识别未启动，请切换镜头重试"
                                count == 0 -> "请让人物入镜"
                                else -> "轻点人物，选择噜噜"
                            }
                            Text(hint, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = Cream, fontSize = 14.sp)
                        }
                        if (active != null) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(CharacterId.LULU_A to "噜噜 A", CharacterId.LULU_B to "噜噜 B",
                                    CharacterId.HUMAN to "真人").forEach { (id, label) ->
                                    val selected = active.selectedCharacter == id
                                    Surface(
                                        onClick = { viewModel.chooseCharacter(id) },
                                        enabled = !state.busy && state.assetsReady,
                                        modifier = Modifier.weight(1f),
                                        color = if (selected) Honey else Color.Transparent,
                                        shape = RoundedCornerShape(20.dp),
                                    ) {
                                        Row(Modifier.height(56.dp), horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically) {
                                            CharacterCatalog.sprite(id)?.let {
                                                Image(it.asImageBitmap(), null, Modifier.size(36.dp))
                                            }
                                            Text(label, color = if (selected) Cocoa else Cream, fontSize = 14.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Box(
                    Modifier.size(80.dp).border(3.dp, Color.White, CircleShape).padding(7.dp)
                        .clip(CircleShape).background(if (state.canCapture) Honey else Color(0x99797068))
                        .semantics { contentDescription = "拍照" }
                        .clickable(enabled = state.canCapture, role = Role.Button, onClick = viewModel::capture),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.busy) CircularProgressIndicator(Modifier.size(28.dp), color = Cream)
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun Pill(label: String, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, colors = ButtonDefaults.buttonColors(
        containerColor = Panel, contentColor = Cream),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp)) {
        Text(label, fontSize = 14.sp)
    }
}

@Composable
internal fun MessageCard(message: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(message) {
        kotlinx.coroutines.delay(3200)
        onDismiss()
    }
    Surface(modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onDismiss), color = Panel) {
        Text(message, Modifier.padding(16.dp), color = Cream)
    }
}
@Composable
private fun PermissionRequired(onRequest: () -> Unit, onSettings: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("需要相机权限才能识别并替换人物")
            Spacer(Modifier.height(16.dp))
            Button(onClick = onRequest) { Text("授予相机权限") }
            OutlinedButton(onClick = onSettings) { Text("打开系统设置") }
        }
    }
}
