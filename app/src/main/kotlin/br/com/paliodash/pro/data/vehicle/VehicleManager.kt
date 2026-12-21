package br.com.paliodash.pro.data.vehicle

import br.com.paliodash.pro.data.local.PalioDao
import br.com.paliodash.pro.domain.VehicleIdentity
import br.com.paliodash.pro.domain.VehicleSelectionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class VehicleManager(private val dao: PalioDao) {
    val profiles = dao.vehicles()
    private val selection = MutableStateFlow<VehicleSelectionState>(VehicleSelectionState.Inactive)
    val state = selection.asStateFlow()

    fun begin() { selection.value = VehicleSelectionState.Detecting }

    suspend fun identify(identity: VehicleIdentity) {
        val rows = dao.readVehicles()
        val exact = identity.vin?.let { vin -> rows.singleOrNull { it.savedVin == vin } }
        if (exact != null) {
            dao.markSelected(exact.id)
            selection.value = VehicleSelectionState.AutoDetected(exact.id, identity)
        } else {
            selection.value = VehicleSelectionState.ManualSelectionRequired(identity, rows.firstOrNull { it.isLastSelected }?.id)
        }
    }

    suspend fun confirm(vehicleId: Int, replace: Boolean = false, bindVin: Boolean = true): Boolean {
        val current = selection.value
        val identity = when (current) {
            is VehicleSelectionState.ManualSelectionRequired -> current.identity
            is VehicleSelectionState.AutoDetected -> current.identity
            is VehicleSelectionState.Confirmed -> current.identity
            else -> null
        }
        val manual = current is VehicleSelectionState.ManualSelectionRequired
        when {
            !manual || !bindVin -> if (!dao.selectVehicleWithoutVin(vehicleId)) return false
            replace && identity?.vin != null -> dao.replaceVehicleVin(vehicleId, identity.vin)
            else -> if (!dao.selectVehicle(vehicleId, identity?.vin)) return false
        }
        selection.value = VehicleSelectionState.Confirmed(vehicleId, identity)
        return true
    }
}
