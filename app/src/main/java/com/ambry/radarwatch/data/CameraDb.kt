package com.ambry.radarwatch.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.ambry.radarwatch.core.Backup
import com.ambry.radarwatch.core.CameraKind
import com.ambry.radarwatch.core.distanceMeters
import com.ambry.radarwatch.core.GeoBox
import com.ambry.radarwatch.core.GeoPoint
import com.ambry.radarwatch.core.METERS_PER_DEGREE
import com.ambry.radarwatch.core.SpeedCamera
import kotlin.math.PI
import kotlin.math.cos

/** Kept in storage that is readable before the first unlock, therefore it must not record where the user was. */
class CameraDb internal constructor(context: Context, name: String = "cameras.db") : SQLiteOpenHelper(context, name, null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE camera(
                source TEXT NOT NULL, ref TEXT NOT NULL, region TEXT NOT NULL, kind TEXT NOT NULL,
                lat REAL NOT NULL, lon REAL NOT NULL, limit_kph INTEGER, travel_deg INTEGER,
                either_way INTEGER NOT NULL, end_lat REAL, end_lon REAL,
                PRIMARY KEY(source, ref))""",
        )
        db.execSQL("CREATE INDEX camera_position ON camera(lat, lon)")
        db.execSQL("CREATE TABLE hidden(id TEXT PRIMARY KEY)")
        db.execSQL("CREATE TABLE region(name TEXT PRIMARY KEY, updated_ms INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE event(time_ms INTEGER NOT NULL, text TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /**
     * Replaces everything previously loaded for [region] so that removed cameras disappear.
     * With [box], it also clears what other regions of the same [source] hold inside that area.
     */
    fun replaceRegion(region: String, cameras: List<SpeedCamera>, updatedMs: Long, source: String? = null, box: GeoBox? = null) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("camera", "region=?", arrayOf(region))
            if (source != null && box != null) {
                db.execSQL(
                    "DELETE FROM camera WHERE source=? AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?",
                    arrayOf<Any>(source, box.south, box.north, box.west, box.east),
                )
            }
            cameras.forEach { insert(db, region, it) }
            db.insertWithOnConflict(
                "region", null,
                ContentValues().apply { put("name", region); put("updated_ms", updatedMs) },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** The source has nothing newer than what is stored. */
    fun confirmRegion(region: String, nowMs: Long) {
        writableDatabase.execSQL("UPDATE region SET updated_ms=? WHERE name=?", arrayOf<Any>(nowMs, region))
    }

    fun addReport(camera: SpeedCamera) = insert(writableDatabase, camera.source, camera)

    /** Nothing is deleted: an update cannot bring the camera back, but the user can. */
    fun hide(camera: SpeedCamera) = hide(writableDatabase, camera.id)

    /** Hidden places that would appear again after [restoreHidden]. */
    fun hiddenCount(): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM camera WHERE source || ':' || ref IN (SELECT id FROM hidden)", null,
    ).use {
        it.moveToFirst()
        it.getInt(0)
    }

    fun restoreHidden() {
        writableDatabase.delete("hidden", null, null)
    }

    fun backup(): Backup = Backup(
        select("source=?", arrayOf(Backup.SOURCE_USER)),
        readableDatabase.rawQuery("SELECT id FROM hidden", null).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
        },
    )

    /** Adds what the backup knows and keeps everything else. */
    fun restore(backup: Backup) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            backup.reports.forEach { insert(db, it.source, it) }
            backup.hidden.forEach { hide(db, it) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun hide(db: SQLiteDatabase, id: String) {
        db.insertWithOnConflict("hidden", null, ContentValues().apply { put("id", id) }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun near(lat: Double, lon: Double, radiusMeters: Double): List<SpeedCamera> = around(lat, lon, radiusMeters, "NOT IN")

    /** Whether the driver marked a camera here as "Not there". */
    fun hiddenNear(lat: Double, lon: Double, radiusMeters: Double): Boolean =
        around(lat, lon, radiusMeters, "IN").any { distanceMeters(lat, lon, it.lat, it.lon) < radiusMeters }

    private fun around(lat: Double, lon: Double, radiusMeters: Double, hidden: String): List<SpeedCamera> {
        val dLat = radiusMeters / METERS_PER_DEGREE
        val dLon = dLat / cos(lat * PI / 180).coerceAtLeast(0.01)
        return select(
            """lat BETWEEN CAST(? AS REAL) AND CAST(? AS REAL)
                 AND lon BETWEEN CAST(? AS REAL) AND CAST(? AS REAL)
                 AND source || ':' || ref $hidden (SELECT id FROM hidden)""",
            arrayOf("${lat - dLat}", "${lat + dLat}", "${lon - dLon}", "${lon + dLon}"),
        )
    }

    private fun select(where: String, args: Array<String>): List<SpeedCamera> =
        readableDatabase.rawQuery(
            "SELECT source, ref, kind, lat, lon, limit_kph, travel_deg, either_way, end_lat, end_lon FROM camera WHERE $where", args,
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(
                    SpeedCamera(
                        cursor.getString(0), cursor.getString(1), CameraKind.valueOf(cursor.getString(2)),
                        cursor.getDouble(3), cursor.getDouble(4),
                        if (cursor.isNull(5)) null else cursor.getInt(5),
                        if (cursor.isNull(6)) null else cursor.getInt(6),
                        cursor.getInt(7) != 0,
                        if (cursor.isNull(8)) null else GeoPoint(cursor.getDouble(8), cursor.getDouble(9)),
                    ),
                )
            }
        }

    fun count(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM camera", null).use {
        it.moveToFirst()
        it.getInt(0)
    }

    fun regionUpdates(): Map<String, Long> =
        readableDatabase.rawQuery("SELECT name, updated_ms FROM region", null).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getLong(1)) }
        }

    /** When a source last confirmed its cameras, 0 while there are only those from the installation. */
    fun lastCheckMs(): Long = regionUpdates().values.maxOrNull() ?: 0

    fun log(timeMs: Long, text: String) {
        writableDatabase.insert(
            "event", null,
            ContentValues().apply { put("time_ms", timeMs); put("text", text) },
        )
        writableDatabase.execSQL("DELETE FROM event WHERE rowid <= (SELECT MAX(rowid) FROM event) - 1000")
    }

    fun recentEvents(limit: Int): List<Pair<Long, String>> =
        readableDatabase.rawQuery("SELECT time_ms, text FROM event ORDER BY rowid DESC LIMIT $limit", null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getLong(0) to cursor.getString(1)) }
        }

    private fun insert(db: SQLiteDatabase, region: String, camera: SpeedCamera) {
        db.insertWithOnConflict(
            "camera", null,
            ContentValues().apply {
                put("source", camera.source)
                put("ref", camera.ref)
                put("region", region)
                put("kind", camera.kind.name)
                put("lat", camera.lat)
                put("lon", camera.lon)
                put("limit_kph", camera.limitKph)
                put("travel_deg", camera.travelDeg)
                put("either_way", camera.eitherWay)
                put("end_lat", camera.end?.lat)
                put("end_lon", camera.end?.lon)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    companion object {
        @Volatile private var instance: CameraDb? = null

        fun get(context: Context): CameraDb = instance ?: synchronized(this) {
            instance ?: CameraDb(context.createDeviceProtectedStorageContext()).also { instance = it }
        }
    }
}
