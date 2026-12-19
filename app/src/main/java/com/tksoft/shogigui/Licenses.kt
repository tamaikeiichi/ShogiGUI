package com.tksoft.shogigui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// アプリに入れている他の人のソフトウェア・データ・フォントと、そのライセンス。
// file は assets/licenses/ のライセンス文
private data class LicensedWork(val name: String, val holder: String, val license: String, val file: String)

private const val GPL = "GNU General Public License v3.0"
private const val APACHE = "Apache License 2.0"

private val LICENSED_WORKS = listOf(
    LicensedWork("Shogi GUI (this app)", "https://github.com/tamaikeiichi/ShogiGUI", GPL, "gpl-3.0.txt"),
    LicensedWork("YaneuraOu (shogi engine)", "Copyright (C) yaneurao and contributors", GPL, "gpl-3.0.txt"),
    LicensedWork("Suisho5 (evaluation function)", "Copyright (C) tayayan", GPL, "gpl-3.0.txt"),
    LicensedWork("AobaNNUE (evaluation function)", "Copyright (C) Hiroshi Yamashita", GPL, "gpl-3.0.txt"),
    LicensedWork("TsuyouraOu 11 mini / micro (evaluation functions)", "Copyright (c) 2026 YaneuraOu Project", "MIT License", "tsuyou11-mit.txt"),
    LicensedWork("Noto Serif JP (font)", "Copyright 2017-2024 Adobe", "SIL Open Font License 1.1", "ofl-1.1.txt"),
    LicensedWork("Tesseract OCR", "Copyright Google LLC and Tesseract contributors", APACHE, "apache-2.0.txt"),
    LicensedWork("tessdata_fast (jpn, eng)", "Copyright Google LLC and Tesseract contributors", APACHE, "apache-2.0.txt"),
    LicensedWork("Tesseract4Android", "Copyright 2019 Adaptech s.r.o., Robert Pösel", APACHE, "apache-2.0.txt"),
    LicensedWork("Leptonica", "Copyright (C) 2001-2020 Leptonica", "BSD 2-Clause License", "leptonica.txt"),
    LicensedWork("libjpeg", "This software is based in part on the work of the Independent JPEG Group", "IJG License", "libjpeg.txt"),
    LicensedWork("libpng", "Copyright (c) 1995-2026 The PNG Reference Library Authors", "PNG Reference Library License v2", "libpng.txt"),
    LicensedWork("AndroidX, Jetpack Compose, Material 3, CameraX, Material Icons", "Copyright The Android Open Source Project", APACHE, "apache-2.0.txt"),
    LicensedWork("Kotlin, kotlinx.coroutines", "Copyright JetBrains s.r.o. and Kotlin contributors", APACHE, "apache-2.0.txt"),
)

// ライセンスの一覧。項目をタップすると、そのライセンス文を見せる
@Composable
fun LicensesScreen(onDismiss: () -> Unit) {
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    val work = LICENSED_WORKS.firstOrNull { it.name == shown }
    Dialog(onDismissRequest = { if (work != null) shown = null else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
                    IconButton(onClick = { if (work != null) shown = null else onDismiss() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.history_close))
                    }
                    Text(work?.name ?: stringResource(R.string.menu_licenses), style = MaterialTheme.typography.titleLarge)
                }
                if (work == null) {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(LICENSED_WORKS) { w ->
                            Column(modifier = Modifier.fillMaxWidth().clickable { shown = w.name }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                                Text(w.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(w.holder, style = MaterialTheme.typography.bodySmall)
                                Text(w.license, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            HorizontalDivider()
                        }
                    }
                } else {
                    val context = LocalContext.current
                    val text = remember(work.file) {
                        runCatching { context.assets.open("licenses/${work.file}").bufferedReader().use { it.readText() } }.getOrDefault("")
                    }
                    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(work.holder, style = MaterialTheme.typography.bodyMedium)
                        Text(work.license, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(bottom = 12.dp))
                        SelectionContainer {
                            Text(text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
                        }
                    }
                }
            }
        }
    }
}
