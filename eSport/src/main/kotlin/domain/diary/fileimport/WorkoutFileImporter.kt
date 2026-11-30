package com.competra.domain.diary.fileimport

/**
 * Разбор файла тренировки с часов (Garmin, Polar, Suunto, Coros) или из Strava — FIT, GPX или TCX (спека
 * `training-plan-stages-3-4.md`, раздел 6.4). Формат определяется по содержимому (FIT — по заголовку `.FIT`, XML — по
 * корневому элементу). Здесь — для веба (`POST /api/diary/import`): разбор без сохранения, черновик тренировки.
 *
 * Порт телефонного парсера — competra-android `domain/diary/fileimport/` (телефон разбирает офлайн), как пара
 * парсеров IOF XML. Общие тестовые файлы и ожидания — `src/test/resources/import/` в обоих репо; меняешь правила
 * здесь — поменяй и там.
 */
object WorkoutFileImporter {

    /** Разбирает содержимое файла. */
    fun parse(bytes: ByteArray): WorkoutImportResult {
        if (bytes.isEmpty()) return WorkoutImportResult.Failure(ImportFailure.CORRUPTED)
        if (FitDecoder.isFit(bytes)) return FitWorkoutParser.parse(bytes)
        return when (XmlWorkoutParsers.rootElement(bytes)) {
            "gpx" -> GpxWorkoutParser.parse(bytes)
            "TrainingCenterDatabase" -> TcxWorkoutParser.parse(bytes)
            else -> WorkoutImportResult.Failure(ImportFailure.UNSUPPORTED_FORMAT)
        }
    }

    /** Расширения, которые открываются как тренировка («Открыть с помощью Competra», выбор файла). */
    val EXTENSIONS: Set<String> = setOf("fit", "gpx", "tcx")
}
