package com.shohin.ferma

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF59B7FF),
                secondary = Color(0xFF8C9EFF),
                background = Color(0xFF080D18),
                surface = Color(0xFF111A2B)
            )) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF080D18)) {
                    ContentFarmScreen { uri -> copyVideoToGallery(uri) }
                }
            }
        }
    }

    private suspend fun copyVideoToGallery(source: Uri): String = withContext(Dispatchers.IO) {
        val resolver = contentResolver
        val name = "JARVIS_${System.currentTimeMillis()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/JARVIS Content Farm")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val destination = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Android не смог создать файл в галерее")
        try {
            resolver.openInputStream(source).use { input ->
                requireNotNull(input) { "Не удалось открыть исходное видео" }
                resolver.openOutputStream(destination).use { output ->
                    requireNotNull(output) { "Не удалось записать видео" }
                    input.copyTo(output)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ready = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                resolver.update(destination, ready, null, null)
            }
            name
        } catch (error: Exception) {
            resolver.delete(destination, null, null)
            throw error
        }
    }
}

@Composable
private fun ContentFarmScreen(onSaveToGallery: suspend (Uri) -> String) {
    var sourceVideo by remember { mutableStateOf<Uri?>(null) }
    var adAsset by remember { mutableStateOf<Uri?>(null) }
    var status by remember { mutableStateOf("Добавь исходное видео и рекламный материал") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val sourcePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) sourceVideo = it
    }
    val adPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) adAsset = it
    }

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .background(Brush.verticalGradient(listOf(Color(0xFF101D35), Color(0xFF080D18))))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(Color(0xFF153A60), RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.AutoAwesome, null, tint = Color(0xFF66C4FF))
            }
            Column(Modifier.padding(start = 12.dp)) {
                Text("JARVIS", fontSize = 25.sp, fontWeight = FontWeight.Black, color = Color.White)
                Text("CONTENT FARM  •  PERSONAL STUDIO", fontSize = 10.sp, color = Color(0xFF8DA9C9))
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF14243B)), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(18.dp)) {
                Text("ПРОИЗВОДСТВО ВИДЕО", color = Color(0xFF83CFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("Твоя личная AI-ферма", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text("Цель: 10 готовых роликов в день", color = Color(0xFFA9BCD4), fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.VideoLibrary, null, tint = Color(0xFF70C6FF))
                    Text("  0 / 10 готовых сегодня", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Text("МАТЕРИАЛЫ", color = Color(0xFF83CFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        SelectionCard("Исходное видео", if (sourceVideo == null) "Выбрать видео из телефона" else "Видео выбрано", sourceVideo != null) {
            sourcePicker.launch(arrayOf("video/*"))
        }
        SelectionCard("Моя реклама", if (adAsset == null) "Выбрать рекламное видео или изображение" else "Реклама выбрана", adAsset != null) {
            adPicker.launch(arrayOf("video/*", "image/*"))
        }
        Text("ПРОИЗВОДСТВЕННЫЙ КОНВЕЙЕР", color = Color(0xFF83CFFF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        WorkflowRow("1", "Анализ и поиск интересных сцен", "Локальная AI-модель")
        WorkflowRow("2", "Нарезка и субтитры", "Распознавание речи")
        WorkflowRow("3", "Рекламная вставка и монтаж", "Сборка вертикального MP4")
        WorkflowRow("4", "Экспорт в галерею", "Movies/JARVIS Content Farm")
        Button(
            onClick = {
                val selected = sourceVideo
                if (selected == null) status = "Сначала выбери исходное видео"
                else if (!busy) {
                    busy = true
                    status = "Проверяю сохранение в галерею…"
                    scope.launch {
                        status = try {
                            "Проверка пройдена: ${onSaveToGallery(selected)}. Сохранена копия исходника, не смонтированный ролик."
                        } catch (error: Exception) {
                            "Ошибка: ${error.message ?: "неизвестная ошибка"}"
                        }
                        busy = false
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.PhotoLibrary, null)
            Text(if (busy) "СОХРАНЕНИЕ…" else "ПРОВЕРИТЬ СОХРАНЕНИЕ В ГАЛЕРЕЮ", Modifier.padding(start = 8.dp))
        }
        Text(status, color = Color(0xFFB8CBE2), fontSize = 12.sp)
        Text(
            "Это первый этап: Android-интерфейс, выбор файлов и реальная запись видео в галерею. AI-анализ, нарезка, субтитры и рекламный монтаж ещё предстоит реализовать.",
            color = Color(0xFF7F94AE), fontSize = 11.sp
        )
    }
}

@Composable
private fun SelectionCard(title: String, description: String, selected: Boolean, onClick: () -> Unit) {
    ElevatedCard(onClick = onClick, colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C2E)), shape = RoundedCornerShape(17.dp)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (selected) Icons.Default.CheckCircle else Icons.Default.Add, null,
                tint = if (selected) Color(0xFF6DDBA5) else Color(0xFF70C6FF), modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(description, color = Color(0xFF91A7C2), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun WorkflowRow(number: String, title: String, detail: String) {
    Row(Modifier.fillMaxWidth().background(Color(0xFF111C2E), RoundedCornerShape(14.dp)).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).background(Color(0xFF18395A), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Text(number, color = Color(0xFF8BD0FF), fontWeight = FontWeight.Bold)
        }
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = Color(0xFF849BB7), fontSize = 10.sp)
        }
    }
}
