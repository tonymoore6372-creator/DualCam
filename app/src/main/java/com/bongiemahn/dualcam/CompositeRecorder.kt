package com.bongiemahn.dualcam

import android.content.ContentValues
import android.content.Context
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.Surface
import java.io.File

/**
 * Wraps MediaRecorder configured to pull its video from a Surface (the one
 * our GL compositor draws into every frame) and audio from the mic, and
 * writes a finished .mp4 to the device's Movies collection.
 */
class CompositeRecorder(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var outputUri: Uri? = null
    private var outputFile: File? = null

    /** Call once to create the recorder and get back the Surface the GL renderer should draw into. */
    fun prepare(width: Int, height: Int): Surface {
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        mr.setAudioSource(MediaRecorder.AudioSource.MIC)
        mr.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        mr.setVideoSize(width, height)
        mr.setVideoEncodingBitRate(10_000_000)
        mr.setVideoFrameRate(30)

        setOutputDestination(mr)

        mr.prepare()
        recorder = mr
        return mr.surface
    }

    private fun setOutputDestination(mr: MediaRecorder) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "DualCam_${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/DualCamRecorder")
            }
            val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            outputUri = uri
            val pfd = context.contentResolver.openFileDescriptor(uri!!, "rw")!!
            mr.setOutputFile(pfd.fileDescriptor)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES),
                "DualCamRecorder"
            ).apply { mkdirs() }
            val file = File(dir, "DualCam_${System.currentTimeMillis()}.mp4")
            outputFile = file
            mr.setOutputFile(file.absolutePath)
        }
    }

    fun start() {
        recorder?.start()
    }

    fun stop() {
        try {
            recorder?.stop()
        } finally {
            recorder?.reset()
            recorder?.release()
            recorder = null
        }
    }
}
