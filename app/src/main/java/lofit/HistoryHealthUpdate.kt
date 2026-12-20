package lofit

internal class HistoryHealthUpdate(history: List<WorkoutSession>) {
    private val newestFirst =
        history
            .filter { it.completedAt != null && !it.id.startsWith("demo-") }
            .sortedByDescending { it.completedAt }

    // LEGACY: Heart rate backfill stops at the first already-saved average.
    val heartRates = newestFirst.takeWhile { it.averageHeartRateBpm == null }
    val missingZoneData =
        newestFirst.drop(heartRates.size).filter {
            it.heartRateMillisByBpm.isEmpty() && it.durationMillis() >= MIN_ZONE_MILLIS
        }
    val weights = newestFirst.takeWhile { it.bodyWeightKg == newestFirst.first().bodyWeightKg }
}
