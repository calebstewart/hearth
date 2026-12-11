package art.calebstew.launcher

import android.util.Log

/**
 * Failures of home's background work that are logged rather than allowed to crash home (a
 * system service throwing, say). [listener] lets tests see them: logged, they would no
 * longer fail a test by crashing it (HomeSmokeTest checks every background failure).
 */
object BackgroundFailures {
    /** Told of each failure as it is logged. Tests only. */
    @Volatile var listener: ((Throwable) -> Unit)? = null

    fun report(tag: String, message: String, e: Throwable) {
        Log.e(tag, message, e)
        listener?.invoke(e)
    }
}
