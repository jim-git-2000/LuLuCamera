package com.lulucamera.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lulucamera.app.camera.PreviewVariant
import com.lulucamera.app.generation.GenerationStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun PhotoPreview(state: CameraUiState, viewModel: CameraViewModel, history: (() -> Unit)?) {
    val capture = requireNotNull(state.capture)
    val preview = requireNotNull(state.preview)
    val generation = state.generationJob
    var showConsent by remember(capture.captureId) { mutableStateOf(false) }
    val hdLabel = if (state.generationMode == "fake") "演示图" else "高清图"
    fun label(variant: PreviewVariant) = when (variant) {
        PreviewVariant.ORIGINAL -> "原图"
        PreviewVariant.INSTANT -> "噜噜图"
        PreviewVariant.HD -> hdLabel
    }
    val versions = buildList {
        add(PreviewVariant.ORIGINAL)
        if (capture.hasReplacements) add(PreviewVariant.INSTANT)
        if (generation?.resultPath != null) add(PreviewVariant.HD)
    }
    // key 同时重置图片与加载状态，避免切图期间显示上一张却保存下一张。
    var loaded by remember(preview.path) { mutableStateOf<Boolean?>(null) }
    Column(Modifier.fillMaxSize().background(Color(0xFF191411)).safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (versions.size == 1) Text("原图", Modifier.padding(14.dp), color = Color.White)
            else versions.forEach { variant ->
                val selected = preview.variant == variant
                Surface(
                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 2.dp).weight(1f),
                    onClick = { viewModel.showPreview(variant) },
                    enabled = !state.busy,
                    color = if (selected) Color(0xFFFFC861) else Color.Transparent,
                    shape = RoundedCornerShape(24.dp),
                ) {
                    Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
                        Text(label(variant), color = if (selected) Color(0xFF211A17) else Color.White, fontSize = 15.sp)
                    }
                }
            }
            if (history != null) TextButton(onClick = history, enabled = !state.busy) { Text("记录") }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
            key(preview.path) {
                val decoded by produceState<Bitmap?>(null) {
                    value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(preview.path) }
                    loaded = value != null
                }
                val bitmap = decoded
                if (bitmap != null) {
                    Image(bitmap.asImageBitmap(), label(preview.variant), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    Text("${bitmap.width} × ${bitmap.height}", Modifier.align(Alignment.BottomEnd)
                        .background(Color(0x88000000)).padding(6.dp), fontSize = 12.sp, color = Color.White)
                } else if (loaded == false) Text("照片无法读取，请重拍", color = Color.White)
                else CircularProgressIndicator()
            }
            state.message?.let { MessageCard(it, viewModel::clearMessage, Modifier.padding(16.dp)) }
        }
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (capture.hasReplacements) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(state.saveBoth, enabled = !state.busy, role = Role.Checkbox,
                        onValueChange = viewModel::setSaveBoth),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Checkbox(checked = state.saveBoth, onCheckedChange = null, enabled = !state.busy)
                    Text("同时保存${label(state.selection.replacement)}和原图", Modifier.padding(start = 10.dp),
                        color = Color.White, fontSize = 16.sp)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = viewModel::retake, modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    enabled = !state.busy) { Text("重拍") }
                Button(onClick = viewModel::saveCurrent, modifier = Modifier.weight(1.8f).heightIn(min = 52.dp),
                    enabled = loaded == true && !state.busy) {
                    if (state.busy) CircularProgressIndicator(Modifier.size(22.dp))
                    else Text(if (state.exports.size == 2) "保存两张" else "保存${label(preview.variant)}")
                }
            }
            if (generation != null) {
                Spacer(Modifier.height(8.dp))
                GenerationStatusCard(generation.status, generation.errorCode, state.generationMode, generation.resultPath != null)
            }
            when (generation?.status) {
                GenerationStatus.FAILED -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = viewModel::retryGeneration, enabled = generation.retryable && !state.busy) { Text("重试高清") }
                    OutlinedButton(enabled = !state.busy, onClick = viewModel::cancelGeneration) { Text("取消任务") }
                }
                GenerationStatus.LOCAL_PENDING, GenerationStatus.QUEUED, GenerationStatus.RUNNING ->
                    OutlinedButton(enabled = !state.busy, onClick = viewModel::cancelGeneration) { Text("取消高清") }
                GenerationStatus.COMPLETED -> Unit
                GenerationStatus.CANCELLED -> if (generation.errorCode == "CANCEL_PENDING") {
                    OutlinedButton(enabled = !state.busy, onClick = viewModel::cancelGeneration) { Text("重试同步取消") }
                } else {
                    Text("可保存现有照片，重拍后发起新任务", color = Color.White)
                }
                GenerationStatus.EXPIRED -> Text("可保存现有照片，重拍后发起新任务", color = Color.White)
                else -> if (viewModel.generationConfigured && capture.hasReplacements) Button(enabled = !state.busy, onClick = {
                    showConsent = true
                }) { Text("生成高清噜噜") }
            }
        }
    }
    if (showConsent) {
        AlertDialog(
            onDismissRequest = { showConsent = false },
            title = { Text("上传照片生成高清版本") },
            text = { Text("将上传原图、即时噜噜图、人物姿态、逐人轮廓和编辑掩码。普通拍照始终在本机完成；服务结果默认 24 小时过期，本地原图和即时图会保留。") },
            confirmButton = {
                Button(onClick = { showConsent = false; viewModel.requestGeneration() }) { Text("同意并生成") }
            },
            dismissButton = { OutlinedButton(onClick = { showConsent = false }) { Text("暂不") } },
        )
    }
}

@Composable
private fun GenerationStatusCard(status: GenerationStatus?, errorCode: String?, mode: String, downloaded: Boolean) {
    val label = when (status) {
        GenerationStatus.LOCAL_PENDING -> "等待网络上传"
        GenerationStatus.QUEUED -> "高清任务排队中"
        GenerationStatus.RUNNING -> "正在生成高清噜噜"
        GenerationStatus.COMPLETED -> when {
            !downloaded -> "生成完成，正在下载并校验…"
            mode == "fake" -> "流程演示完成（非 AI 高清生成）"
            mode == "diffusers" -> "高清结果已就绪"
            else -> "结果已下载"
        }
        GenerationStatus.FAILED -> when (errorCode) {
            "PEOPLE_OVERLAP" -> "人物距离过近，请分开站位后重拍"
            "NO_CHARACTER_SELECTED", "EMPTY_EDIT_MASK" -> "未找到可替换人物，请重拍并选择噜噜"
            "SERVICE_NOT_CONFIGURED", "MODEL_NOT_CONFIGURED" -> "高清服务尚未配置，可先保存现有照片"
            "QUEUE_FULL", "RATE_LIMITED" -> "服务繁忙，请稍后重试"
            "NETWORK_ERROR" -> "网络连接失败，可稍后重试；现有照片已保留"
            "GENERATION_TIMEOUT", "INFERENCE_PROCESS_EXITED" -> "服务生成超时或中断，可点击重试"
            "EMPTY_INSTANCE_MASK" -> "人物轮廓不清晰，请调整光线后重拍"
            "WORKER_INTERRUPTED" -> "服务曾中断，请点击重试"
            else -> "生成未成功，现有照片已保留"
        }
        GenerationStatus.CANCELLED -> if (errorCode == "CANCEL_PENDING") "正在同步取消请求，断网时将自动重试" else "高清任务已取消"
        GenerationStatus.EXPIRED -> "高清结果已过期"
        null -> "原图和即时噜噜图仅保存在本机"
    }
    Surface(color = Color(0xCC18130F), shape = RoundedCornerShape(16.dp)) {
        Text(label, modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp), color = Color.White)
    }
}
