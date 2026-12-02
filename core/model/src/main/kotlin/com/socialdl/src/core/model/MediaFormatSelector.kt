package com.socialdl.src.core.model

/**
 * Pure format selection shared by batch UI previews (`:core:ui`) and JIT resolution (`:core:download`).
 *
 * - **VIDEO**: exact height cap (`<= targetHeight` max, else lowest above) + container-copyable tie-break.
 * - **AUDIO**: VBR-tolerant bitrate band (`target ± max(8, 6%)`) + container-copyable tie-break.
 * - **IMAGE**: first candidate.
 */
object MediaFormatSelector {

    fun select(
        item: MediaItem,
        kind: FormatKind,
        targetHeight: Int? = null,
        targetBitrateKbps: Int? = null,
        preferredContainer: MediaContainer? = null,
    ): MediaFormat? = selectFromCandidates(
        candidates = when (kind) {
            FormatKind.IMAGE -> item.imageFormats
            FormatKind.AUDIO -> item.audioFormats
            FormatKind.VIDEO -> item.videoFormats
        },
        kind = kind,
        targetHeight = targetHeight,
        targetBitrateKbps = targetBitrateKbps,
        preferredContainer = preferredContainer,
    )

    fun selectFromCandidates(
        candidates: List<MediaFormat>,
        kind: FormatKind,
        targetHeight: Int? = null,
        targetBitrateKbps: Int? = null,
        preferredContainer: MediaContainer? = null,
    ): MediaFormat? = when {
        candidates.isEmpty() -> null
        kind == FormatKind.IMAGE -> candidates.first()
        kind == FormatKind.AUDIO -> selectByMetric(
            candidates,
            targetBitrateKbps,
            targetBitrateKbps?.let { maxOf(8, (it * 0.06).toInt()) } ?: 0,
            preferredContainer,
            MediaFormat::bitrateKbps,
            MediaContainer::audioCopyable,
        )
        else -> selectByMetric(
            candidates,
            targetHeight,
            0,
            preferredContainer,
            MediaFormat::height,
            MediaContainer::videoCopyable,
        )
    }

    private fun selectByMetric(
        candidates: List<MediaFormat>,
        target: Int?,
        tolerance: Int,
        preferredContainer: MediaContainer?,
        metric: (MediaFormat) -> Int?,
        isCopyable: (MediaContainer, String?) -> Boolean,
    ): MediaFormat? {
        if (target == null) {
            val top = candidates.firstOrNull()?.let(metric)
            return pickBest(candidates, preferredContainer, metric, isCopyable) { top == null || it == top }
        }
        val bandLow = target - tolerance
        val bandHigh = target + tolerance
        var hasInBand = false
        var bestBelow: Int? = null
        var lowestAbove: Int? = null
        for (format in candidates) {
            val value = metric(format) ?: continue
            when {
                value in bandLow..bandHigh -> hasInBand = true
                value < bandLow -> if (bestBelow == null || value > bestBelow) bestBelow = value
                else -> if (lowestAbove == null || value < lowestAbove) lowestAbove = value
            }
        }
        return when {
            hasInBand -> pickBest(candidates, preferredContainer, metric, isCopyable) { it != null && it in bandLow..bandHigh }
            bestBelow != null -> pickBest(candidates, preferredContainer, metric, isCopyable) { it == bestBelow }
            lowestAbove != null -> pickBest(candidates, preferredContainer, metric, isCopyable) { it == lowestAbove }
            else -> pickBest(candidates, preferredContainer, metric, isCopyable) { true }
        }
    }

    private fun pickBest(
        candidates: List<MediaFormat>,
        preferredContainer: MediaContainer?,
        metric: (MediaFormat) -> Int?,
        isCopyable: (MediaContainer, String?) -> Boolean,
        matches: (Int?) -> Boolean,
    ): MediaFormat? {
        var bestAny: MediaFormat? = null
        var bestAnyScore = Int.MIN_VALUE
        var bestCopyable: MediaFormat? = null
        var bestCopyableScore = Int.MIN_VALUE
        for (format in candidates) {
            val value = metric(format)
            if (!matches(value)) continue
            val score = value ?: Int.MIN_VALUE
            if (bestAny == null || score > bestAnyScore) {
                bestAny = format
                bestAnyScore = score
            }
            if (preferredContainer != null && isCopyable(preferredContainer, format.codec) &&
                (bestCopyable == null || score > bestCopyableScore)
            ) {
                bestCopyable = format
                bestCopyableScore = score
            }
        }
        return bestCopyable ?: bestAny
    }
}
