package lofit

internal class HistoryHealthUpdate(history: List<WorkoutSession>) {
    private val newestFirst =
        history
            .filter { it.completedAt != null && !it.id.startsWith("demo-") }
            .sortedByDescending { it.completedAt }

    val lastHeartRateTime = newestFirst.mapNotNull { it.heartRateProgress?.lastTime }.maxOrNull()
    val heartRates = newestFirst.takeWhile {
        lastHeartRateTime == null || it.completedAt!! > lastHeartRateTime
    }
    val weights = newestFirst.takeWhile { it.bodyWeightKg == newestFirst.first().bodyWeightKg }
}
