package com.worklog.app.pdf

import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import java.io.FileOutputStream

/**
 * Feeds the already generated invoice PDF to Android's print framework. The bytes are written
 * unchanged, so printed output is identical to saved and shared output.
 */
class InvoicePrintAdapter(
    @Suppress("UNUSED_PARAMETER") context: Context,
    private val documentName: String,
    private val pdfBytes: ByteArray,
) : PrintDocumentAdapter() {

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes?,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback?,
        extras: Bundle?,
    ) {
        if (callback == null) return
        if (cancellationSignal?.isCanceled == true) {
            callback.onLayoutCancelled()
            return
        }
        callback.onLayoutFinished(documentInfo(), true)
    }

    internal fun documentInfo(): PrintDocumentInfo =
        PrintDocumentInfo.Builder(documentName)
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
            .build()

    /** Writes the generated PDF unchanged. Shared by [onWrite] and verifiable in tests. */
    internal fun writePdf(destination: ParcelFileDescriptor) {
        FileOutputStream(destination.fileDescriptor).use { output ->
            output.write(pdfBytes)
            output.flush()
        }
    }

    override fun onWrite(
        pages: Array<out PageRange>?,
        destination: ParcelFileDescriptor?,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback?,
    ) {
        if (callback == null) return
        if (destination == null) {
            callback.onWriteFailed("No output destination")
            return
        }
        if (cancellationSignal?.isCanceled == true) {
            callback.onWriteCancelled()
            return
        }
        try {
            writePdf(destination)
            if (cancellationSignal?.isCanceled == true) {
                callback.onWriteCancelled()
            } else {
                callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            }
        } catch (error: Exception) {
            callback.onWriteFailed(error.message)
        }
    }
}
