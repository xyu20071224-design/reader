package com.linguareader.shared.alignment

internal data class SourceUnitPosition(val unit: AlignedUnit, val source: ReviewedSpan)
internal data class SourceProjection(val side: BookSide, val units: List<SourceUnitPosition>)

internal object CorpusPositionProjection {
    /** Stable output order consumes each real input sentence once, including non-language units. */
    fun source(document: AlignmentDocument, chapters: List<AlignmentChapter>): SourceProjection {
        CorpusExecution.requireDocument(document)
        val side = BookSide.build(SideKind.SOURCE, chapters)
        var cursor = 0
        val positions = document.units.mapIndexed { index, unit ->
            check(unit.sourceSpanSize <= side.sentCount - cursor) { "Output source span exceeds actual input at unit=$index" }
            val span = ReviewedSpan(cursor, unit.sourceSpanSize)
            val paragraph = side.sentParagraph[cursor]
            val chapter = side.paraChapter[paragraph]
            check(unit.sourceChapter == chapter && unit.sourceIndexInParagraph == side.sentIdxInPara[cursor] &&
                ReviewedSpanLocator.sameText(unit.sourceParagraph, side.paraText[paragraph])) {
                "Output source coordinates are out of order/duplicated at unit=$index position=$cursor"
            }
            check(span.indices.all { side.paraChapter[side.sentParagraph[it]] == chapter } &&
                ReviewedSpanLocator.sameText(unit.sourceText, ReviewedSpanLocator.text(side, span))) {
                "Output source complete text/span mismatch at unit=$index position=$cursor span=${span.size}"
            }
            cursor += span.size
            SourceUnitPosition(unit, span)
        }
        check(cursor == side.sentCount) { "Output omitted actual input sentences: consumed=$cursor actual=${side.sentCount}" }
        val total = side.sentLangUnit.count { it }
        check(document.stats.sourceSentenceTotal == total) { "Source sentence denominator mismatch" }
        val actualAligned = positions.filter { it.unit.status == AlignmentStatus.ALIGNED }
            .flatMap { it.source.indices }.count { side.sentLangUnit[it] }
        check(document.stats.sourceSentencesAligned == actualAligned) { "Actual aligned source sentence count disagrees with stats" }
        return SourceProjection(side, positions)
    }
}
