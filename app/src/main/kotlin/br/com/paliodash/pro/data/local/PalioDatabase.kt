package br.com.paliodash.pro.data.local

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import br.com.paliodash.pro.domain.FactoryVehicle
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "vehicle_profiles", indices = [Index(value = ["savedVin"], unique = true)])
data class VehicleRow(
    @PrimaryKey val id: Int,
    val name: String,
    val brand: String,
    val model: String,
    val year: Int,
    val engine: String,
    val ecu: String,
    val savedVin: String?,
    val obdProtocolHint: String,
    val currentFuelType: String,
    val knowledgeBaseKey: String,
    val isLastSelected: Boolean,
)

@Entity(tableName = "trips", indices = [Index("vehicleId")])
data class TripRow(
    @PrimaryKey val id: String,
    val startedAt: Long,
    val updatedAt: Long,
    val km: Double,
    val liters: Double,
    val average: Double?,
    val cost: Double,
    @ColumnInfo(defaultValue = "1") val vehicleId: Int = 1,
    @ColumnInfo(defaultValue = "0") val manualSnapshot: Boolean = false,
    val summaryJson: String? = null,
)

@Entity(tableName = "ai_diagnoses", indices = [Index("tripId"), Index("vehicleId")],
    foreignKeys = [
        ForeignKey(entity = TripRow::class, parentColumns = ["id"], childColumns = ["tripId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = VehicleRow::class, parentColumns = ["id"], childColumns = ["vehicleId"]),
    ])
data class DiagnosisRow(
    @PrimaryKey val id: String,
    val tripId: String,
    val vehicleId: Int,
    val createdAt: Long,
    val status: String,
    val inputJson: String,
    val outputJson: String? = null,
    val error: String? = null,
    val cachedInputTokens: Int? = null,
)

@Entity(tableName = "maintenance", indices = [Index("vehicleId")])
data class MaintenanceRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val dueKm: Double,
    @ColumnInfo(defaultValue = "1") val vehicleId: Int = 1,
)

@Entity(tableName = "fuel_settings")
data class FuelRow(
    @PrimaryKey val id: Int = 1,
    val fuel: String,
    val ethanolPercent: Double,
    val efficiency: Double,
    val price: Double,
    val startingOdometer: Double,
    val voice: Boolean,
)

@Dao
interface PalioDao {
    @Query("SELECT * FROM vehicle_profiles ORDER BY id")
    fun vehicles(): Flow<List<VehicleRow>>
    @Query("SELECT * FROM vehicle_profiles ORDER BY id")
    suspend fun readVehicles(): List<VehicleRow>
    @Query("SELECT * FROM vehicle_profiles WHERE id = :id")
    suspend fun vehicle(id: Int): VehicleRow?
    @Query("UPDATE vehicle_profiles SET isLastSelected = CASE WHEN id = :id THEN 1 ELSE 0 END")
    suspend fun markSelected(id: Int)
    @Query("UPDATE vehicle_profiles SET savedVin = :vin WHERE id = :id")
    suspend fun setVin(id: Int, vin: String)
    @Query("UPDATE vehicle_profiles SET currentFuelType = :fuel WHERE id = :id")
    suspend fun updateProfileFuel(id: Int, fuel: String)

    @Transaction
    suspend fun selectVehicle(id: Int, vin: String?): Boolean {
        val row = vehicle(id) ?: return false
        if (FactoryVehicle.byId(id)?.isGeneric == true) {
            markSelected(id)
            return true
        }
        if (vin != null && row.savedVin != null && row.savedVin != vin) return false
        if (vin != null) setVin(id, vin)
        markSelected(id)
        return true
    }

    @Transaction
    suspend fun selectVehicleWithoutVin(id: Int): Boolean {
        if (vehicle(id) == null) return false
        markSelected(id)
        return true
    }

    @Transaction
    suspend fun replaceVehicleVin(id: Int, vin: String) {
        setVin(id, vin)
        markSelected(id)
    }

    @Query("SELECT startedAt, km, liters, cost FROM trips WHERE vehicleId = :vehicleId AND manualSnapshot = 0 AND startedAt >= :first AND startedAt < :end ORDER BY startedAt")
    fun period(vehicleId: Int, first: Long, end: Long): Flow<List<br.com.paliodash.pro.domain.PeriodPoint>>

    @Query("SELECT * FROM trips WHERE vehicleId = :vehicleId AND manualSnapshot = 0 ORDER BY startedAt DESC LIMIT 30")
    fun trips(vehicleId: Int = 1): Flow<List<TripRow>>
    @Query("SELECT * FROM trips WHERE vehicleId = :vehicleId AND manualSnapshot = 0 ORDER BY startedAt DESC")
    suspend fun tripsForExport(vehicleId: Int): List<TripRow>
    @Query("SELECT COALESCE(SUM(km), 0.0) FROM trips WHERE vehicleId = :vehicleId AND manualSnapshot = 0")
    fun distance(vehicleId: Int = 1): Flow<Double>
    @Query("SELECT * FROM maintenance WHERE vehicleId = :vehicleId ORDER BY dueKm")
    fun maintenance(vehicleId: Int = 1): Flow<List<MaintenanceRow>>
    @Query("SELECT * FROM fuel_settings WHERE id = :vehicleId")
    fun settings(vehicleId: Int = 1): Flow<FuelRow?>
    @Query("SELECT * FROM fuel_settings WHERE id = :vehicleId")
    suspend fun readFuel(vehicleId: Int): FuelRow?
    @Upsert suspend fun saveTrip(trip: TripRow)

    @Query("SELECT * FROM ai_diagnoses WHERE vehicleId = :vehicleId ORDER BY createdAt DESC LIMIT 30")
    fun diagnoses(vehicleId: Int): Flow<List<DiagnosisRow>>
    @Query("SELECT * FROM ai_diagnoses WHERE id = :id")
    suspend fun diagnosis(id: String): DiagnosisRow?
    @Query("SELECT id FROM ai_diagnoses WHERE status = 'PENDING_ANALYSIS' ORDER BY createdAt")
    suspend fun pending(): List<String>
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDiagnosis(row: DiagnosisRow)
    @Query("UPDATE ai_diagnoses SET status = :status, outputJson = :json, error = :error, cachedInputTokens = :cache WHERE id = :id")
    suspend fun completeDiagnosis(id: String, status: String, json: String?, error: String?, cache: Int? = null)

    @Query("UPDATE ai_diagnoses SET status = 'PENDING_ANALYSIS', error = NULL WHERE id = :id AND status = 'FAILED'")
    suspend fun retryDiagnosis(id: String)

    @Transaction
    suspend fun finishTrip(trip: TripRow, diagnosis: DiagnosisRow?) {
        saveTrip(trip)
        if (diagnosis != null) insertDiagnosis(diagnosis)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun initializeSettings(settings: FuelRow)
    @Query("UPDATE fuel_settings SET fuel = :fuel, ethanolPercent = :ethanol, efficiency = :efficiency, price = :price, voice = :voice WHERE id = :vehicleId")
    suspend fun updateFuel(vehicleId: Int, fuel: String, ethanol: Double, efficiency: Double, price: Double, voice: Boolean)
    @Query("UPDATE fuel_settings SET startingOdometer = :km - (SELECT COALESCE(SUM(km), 0.0) FROM trips WHERE vehicleId = :vehicleId AND manualSnapshot = 0) WHERE id = :vehicleId")
    suspend fun updateOdometer(vehicleId: Int, km: Double)
    @Transaction
    suspend fun saveFuel(defaults: FuelRow, fuel: String, ethanol: Double, efficiency: Double, price: Double, voice: Boolean) {
        initializeSettings(defaults)
        updateFuel(defaults.id, fuel, ethanol, efficiency, price, voice)
        updateProfileFuel(defaults.id, fuel)
    }
    @Transaction
    suspend fun saveOdometer(defaults: FuelRow, km: Double) {
        initializeSettings(defaults)
        updateOdometer(defaults.id, km)
    }

    @Insert suspend fun addMaintenance(item: MaintenanceRow)
    @Delete suspend fun removeMaintenance(item: MaintenanceRow)
}

@Database(entities = [TripRow::class, MaintenanceRow::class, FuelRow::class, VehicleRow::class,
    DiagnosisRow::class], version = 2, exportSchema = true)
abstract class PalioDatabase : RoomDatabase() {
    abstract fun dao(): PalioDao

    companion object {
        internal fun open(context: Context): PalioDatabase =
            Room.databaseBuilder(context, PalioDatabase::class.java, "paliodash.db")
                .addMigrations(MIGRATION_1_2)
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) = seedVehicles(db, initialCreate = true)
                    override fun onOpen(db: SupportSQLiteDatabase) = seedVehicles(db, initialCreate = false)
                }).build()

        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS vehicle_profiles (id INTEGER NOT NULL, name TEXT NOT NULL, brand TEXT NOT NULL, model TEXT NOT NULL, year INTEGER NOT NULL, engine TEXT NOT NULL, ecu TEXT NOT NULL, savedVin TEXT, obdProtocolHint TEXT NOT NULL, currentFuelType TEXT NOT NULL, knowledgeBaseKey TEXT NOT NULL, isLastSelected INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_vehicle_profiles_savedVin ON vehicle_profiles (savedVin)")
                db.execSQL("ALTER TABLE trips ADD COLUMN vehicleId INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE trips ADD COLUMN manualSnapshot INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE trips ADD COLUMN summaryJson TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_trips_vehicleId ON trips (vehicleId)")
                db.execSQL("ALTER TABLE maintenance ADD COLUMN vehicleId INTEGER NOT NULL DEFAULT 1")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_maintenance_vehicleId ON maintenance (vehicleId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS ai_diagnoses (id TEXT NOT NULL, tripId TEXT NOT NULL, vehicleId INTEGER NOT NULL, createdAt INTEGER NOT NULL, status TEXT NOT NULL, inputJson TEXT NOT NULL, outputJson TEXT, error TEXT, cachedInputTokens INTEGER, PRIMARY KEY(id), FOREIGN KEY(tripId) REFERENCES trips(id) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(vehicleId) REFERENCES vehicle_profiles(id) ON UPDATE NO ACTION ON DELETE NO ACTION)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ai_diagnoses_tripId ON ai_diagnoses (tripId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_ai_diagnoses_vehicleId ON ai_diagnoses (vehicleId)")
                seedVehicles(db, initialCreate = true)
                db.execSQL("UPDATE vehicle_profiles SET currentFuelType = COALESCE((SELECT fuel FROM fuel_settings WHERE id = 1), 'GASOLINE') WHERE id = 1")
            }
        }

        private fun seedVehicles(db: SupportSQLiteDatabase, initialCreate: Boolean = true) {
            for (vehicle in FactoryVehicle.entries) {
                db.execSQL("INSERT OR IGNORE INTO vehicle_profiles (id,name,brand,model,year,engine,ecu,savedVin,obdProtocolHint,currentFuelType,knowledgeBaseKey,isLastSelected) VALUES (?,?,?,?,?,?,?,NULL,?,?,?,?)",
                    arrayOf<Any>(vehicle.id, vehicle.title, vehicle.brand, vehicle.model, vehicle.year, vehicle.engine,
                        vehicle.ecu, vehicle.protocolHint, "GASOLINE", vehicle.knowledgeBase,
                        if (initialCreate && vehicle.id == 1) 1 else 0))
            }
        }
    }
}
