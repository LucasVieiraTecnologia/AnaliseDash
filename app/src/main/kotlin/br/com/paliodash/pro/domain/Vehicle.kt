package br.com.paliodash.pro.domain

internal enum class FactoryVehicle(
    val id: Int, val title: String, val model: String, val year: Int, val engine: String,
    val displacementCc: Int, val ecu: String, val protocolHint: String, val knowledgeBase: String,
    val brand: String = "Fiat", val isGeneric: Boolean = false,
) {
    PALIO(1, "Palio Fire Economy 1.0 2010", "Palio Fire Economy", 2010, "Fire 1.0 8V Flex", 999,
        "Marelli IAW 4AFB / 4GF · confirmar", "KWP2000 · verificar", "kb_palio_2010"),
    STRADA(2, "Strada Working 1.4 2012/13", "Strada Working", 2012, "Fire 1.4 8V Flex", 1368,
        "Marelli IAW 4GF / 7GF · confirmar", "KWP2000/CAN · verificar", "kb_strada_2012_13"),
    ARGO(3, "Argo Drive 1.3 2018", "Argo Drive", 2018, "Firefly 1.3 8V Flex", 1332,
        "Marelli IAW 10GF · confirmar", "CAN ISO 15765-4 · verificar", "kb_argo_2018"),
    OTHER_10(4, "Outro veículo 1.0 (OBD-II)", "Universal 1.0", 2015, "1.0 Flex / Gasolina", 999,
        "OBD-II multimarcas", "Auto (KWP / ISO / CAN)", "kb_generic_obd", brand = "Multimarcas", isGeneric = true),
    OTHER_14(5, "Outro veículo 1.3 / 1.4 (OBD-II)", "Universal 1.3/1.4", 2015, "1.3 / 1.4 Flex / Gasolina", 1368,
        "OBD-II multimarcas", "Auto (KWP / ISO / CAN)", "kb_generic_obd", brand = "Multimarcas", isGeneric = true),
    OTHER_16(6, "Outro veículo 1.5 / 1.6 (OBD-II)", "Universal 1.5/1.6", 2015, "1.5 / 1.6 Flex / Gasolina", 1598,
        "OBD-II multimarcas", "Auto (KWP / ISO / CAN)", "kb_generic_obd", brand = "Multimarcas", isGeneric = true),
    OTHER_20(7, "Outro veículo 1.8 / 2.0+ (OBD-II)", "Universal 1.8/2.0", 2015, "1.8 / 2.0+ Flex / Gasolina", 1998,
        "OBD-II multimarcas", "Auto (KWP / ISO / CAN)", "kb_generic_obd", brand = "Multimarcas", isGeneric = true);

    companion object {
        fun byId(id: Int?): FactoryVehicle? = entries.firstOrNull { it.id == id }
    }
}

internal data class VehicleIdentity(val vin: String?, val calibrationIds: List<String>, val protocol: String?)

internal sealed interface VehicleSelectionState {
    data object Detecting : VehicleSelectionState
    data class ManualSelectionRequired(val identity: VehicleIdentity, val suggested: Int?) : VehicleSelectionState
    data class AutoDetected(val vehicleId: Int, val identity: VehicleIdentity) : VehicleSelectionState
    data class Confirmed(val vehicleId: Int, val identity: VehicleIdentity?) : VehicleSelectionState
    data object Inactive : VehicleSelectionState
}
