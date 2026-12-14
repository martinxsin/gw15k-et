package cz.gw15ket.app.protocol

/**
 * Common interface implemented by the real GoodWe UDP client and the offline Demo simulator.
 */
interface InverterClient {
    suspend fun readSnapshot(): InverterSnapshot

    suspend fun saveEcoSlot(slot: EcoModeSlot, activateEcoMode: Boolean = true)

    suspend fun saveEcoSlots(slots: List<EcoModeSlot>, activateEcoMode: Boolean = true)

    suspend fun setOperationMode(mode: OperationMode)

    suspend fun startManualCharging(powerPercent: Int, targetSoc: Int)

    suspend fun stopManualCharging()

    suspend fun setMinSocProtection(minSocOnGrid: Int, minSocOffGrid: Int? = null)

    suspend fun syncInverterTime()

    fun close() {}
}
