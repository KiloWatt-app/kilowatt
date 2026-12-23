package app.kilowatt.suivi

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.LocalDate
import java.time.Period

const val SAMSUNG_HEALTH = "com.sec.android.app.shealth"

data class PasDuJour(val date: LocalDate, val pas: Long, val samsung: Boolean)

/** Lecture des pas dans Santé Connect (Health Connect). */
class Pas(private val context: Context) {
    companion object {
        val AUTORISATION = HealthPermission.getReadPermission(StepsRecord::class)
        val AUTORISATIONS = setOf(AUTORISATION)
        const val FOND = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND

        // Santé Connect ne donne pas accès à plus de 30 jours avant l'autorisation.
        const val JOURS_MAX = 30
    }

    private val client get() = HealthConnectClient.getOrCreate(context)

    fun disponible() = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    fun aInstaller() =
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED

    suspend fun autorise() = AUTORISATION in client.permissionController.getGrantedPermissions()

    /** Lecture appli fermée, pour le widget : "accorde", "a_demander" ou "indisponible". */
    suspend fun fond(): String {
        if (!disponible()) return "indisponible"
        val statut = client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)
        if (statut != HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) return "indisponible"
        val accordees = client.permissionController.getGrantedPermissions()
        return when {
            AUTORISATION !in accordees -> "indisponible"
            FOND in accordees -> "accorde"
            else -> "a_demander"
        }
    }

    /**
     * Pas par jour. Samsung Health écrit un total par journée entière, que le dédoublonnage de
     * Santé Connect peut additionner à tort avec le compteur du téléphone : quand Samsung Health
     * a un total pour un jour, il est donc pris seul. Sinon, total de Santé Connect.
     */
    suspend fun lire(jours: Int): List<PasDuJour> {
        val aujourdhui = LocalDate.now()
        val debut = aujourdhui.minusDays(jours.coerceIn(1, JOURS_MAX) - 1L)
        val samsung = totaux(debut, aujourdhui, setOf(DataOrigin(SAMSUNG_HEALTH)))
        val tous = totaux(debut, aujourdhui, emptySet())
        return choisir(samsung, tous)
    }

    private suspend fun totaux(debut: LocalDate, fin: LocalDate, origines: Set<DataOrigin>): Map<LocalDate, Long> =
        client.aggregateGroupByPeriod(
            AggregateGroupByPeriodRequest(
                metrics = setOf(StepsRecord.COUNT_TOTAL),
                // jusqu'à minuit et non « maintenant » : sinon un total à la journée serait compté au prorata
                timeRangeFilter = TimeRangeFilter.between(
                    debut.atStartOfDay(), fin.plusDays(1).atStartOfDay()
                ),
                timeRangeSlicer = Period.ofDays(1),
                dataOriginFilter = origines
            )
        ).mapNotNull { t -> t.result[StepsRecord.COUNT_TOTAL]?.let { t.startTime.toLocalDate() to it } }.toMap()
}

internal fun choisir(samsung: Map<LocalDate, Long>, tous: Map<LocalDate, Long>): List<PasDuJour> =
    (samsung.keys + tous.keys).sorted().mapNotNull { jour ->
        val s = samsung[jour] ?: 0
        val n = if (s > 0) s else tous[jour] ?: 0
        if (n > 0) PasDuJour(jour, n, s > 0) else null
    }
