package com.faceattendance.kiosk.core.log

import android.util.Log
import com.faceattendance.kiosk.BuildConfig

/**
 * The only logger the app uses. Never pass names, employee codes, PINs, embeddings or images.
 * In release builds only warnings/errors with a fixed tag are emitted and R8 strips v/d/i.
 */
object SafeLog {
    private const val TAG = "FaceAttendance"
    fun d(msg: String) { if (BuildConfig.DEBUG) Log.d(TAG, msg) }
    fun i(msg: String) { if (BuildConfig.DEBUG) Log.i(TAG, msg) }
    fun w(msg: String, t: Throwable? = null) {
        if (BuildConfig.DEBUG) Log.w(TAG, msg, t) else Log.w(TAG, msg + (t?.let { " (${it.javaClass.simpleName})" } ?: ""))
    }
    fun e(msg: String, t: Throwable? = null) {
        if (BuildConfig.DEBUG) Log.e(TAG, msg, t) else Log.e(TAG, msg + (t?.let { " (${it.javaClass.simpleName})" } ?: ""))
    }
}
