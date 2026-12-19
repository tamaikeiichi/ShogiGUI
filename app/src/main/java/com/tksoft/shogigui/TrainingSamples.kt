package com.tksoft.shogigui

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.PointF
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 盤の読み取りを学習し直すための見本。画像から読み込んだ局面の編集を完了したとき、
// 写真・盤の四隅・読み取った局面・直した局面を、アプリ専用の files/training/ に残す。
// 開発用のビルド (デバッグ版) だけで残し、ストアで配る版では何も残さない。
// 取り出し方: tools/board_recognition/pull_samples.sh
object TrainingSamples {
    private const val TAG = "TrainingSamples"
    private const val MAX_SAMPLES = 1000

    fun enabled(context: Context) = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    fun save(
        context: Context, bitmap: Bitmap, corners: List<PointF>, fromGote: Boolean, tsume: Boolean,
        recognizedSfen: String?, correctedSfen: String,
    ) {
        if (!enabled(context) || corners.size != 4) return
        try {
            val dir = File(context.filesDir, "training").apply { mkdirs() }
            val name = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            File(dir, "$name.jpg").outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            val json = JSONObject()
                .put("version", 1)
                .put("image", "$name.jpg")
                .put("width", bitmap.width).put("height", bitmap.height)
                // 左上・右上・右下・左下 (写真の座標)。後手から見た盤なら、写真の左上は 1 筋 9 段
                .put("corners", JSONArray().apply { corners.forEach { put(it.x.toDouble()); put(it.y.toDouble()) } })
                .put("fromGote", fromGote)
                // 詰将棋として読んだときは、後手の持ち駒は写真に写っていない (残りの駒全部)
                .put("tsume", tsume)
                .put("recognized", recognizedSfen ?: JSONObject.NULL)
                .put("corrected", correctedSfen)
            File(dir, "$name.json").writeText(json.toString(1))
            // 古いものから消して、数を抑える
            dir.listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name }?.dropLast(MAX_SAMPLES)?.forEach {
                it.delete(); File(dir, it.name.removeSuffix(".json") + ".jpg").delete()
            }
            Log.i(TAG, "saved $name")
        } catch (e: Exception) {
            Log.w(TAG, "save failed", e)
        }
    }
}
