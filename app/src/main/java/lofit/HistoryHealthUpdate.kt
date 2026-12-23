package lofit

internal class HistoryHealthUpdate(history: List<WorkoutSession>) {
    private val newestFirst =
        history
            .filter { it.completedAt != null && it.demoLabel?.startsWith("demo-") != true }
            .sortedByDescending { it.completedAt }

    // Sensor workouts are complete locally and must not advance the Health Connect cursor.
    private val fromHealthConnect = newestFirst.filterNot { it.hasSensorHeartRate }
    val lastHeartRateTime =
        fromHealthConnect.mapNotNull { it.heartRateProgress?.lastTime }.maxOrNull()
    val heartRates = fromHealthConnect.takeWhile {
        lastHeartRateTime == null || it.completedAt!! > lastHeartRateTime
    }
    val weights = newestFirst.takeWhile { it.bodyWeightKg == newestFirst.first().bodyWeightKg }
}
