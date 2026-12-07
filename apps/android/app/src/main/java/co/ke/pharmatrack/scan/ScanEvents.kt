package co.ke.pharmatrack.scan

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** Barcodes read by a wedge scanner (MainActivity) or the camera, for whichever screen is listening. */
object ScanEvents {
    private val _scans = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val scans: SharedFlow<String> = _scans
    fun emit(code: String) { _scans.tryEmit(code) }
}
