package com.hajimiledger.core.parser

import com.hajimiledger.core.model.CaptureChannel

data class RawCaptureEvent(
    val channel: CaptureChannel,
    val packageName: String,
    val title: String,
    val text: String,
    val occurredAtEpochMs: Long,
    val sourceInstanceKey: String? = null,
    val windowHint: String? = null
) {
    init {
        require(packageName.isNotBlank()) { "packageName must not be blank" }
        require(occurredAtEpochMs >= 0L) { "occurredAtEpochMs must be non-negative: $occurredAtEpochMs" }
        if (sourceInstanceKey != null) {
            require(sourceInstanceKey.isNotBlank()) { "sourceInstanceKey must not be blank when provided" }
        }
    }
}
