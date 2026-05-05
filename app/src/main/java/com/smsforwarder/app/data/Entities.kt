package com.smsforwarder.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "forward_log")
data class ForwardLogEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "ts") val timestamp: Long,
    @ColumnInfo(name = "sender") val sender: String,
    @ColumnInfo(name = "body") val body: String,
    @ColumnInfo(name = "destination") val destination: String,
    @ColumnInfo(name = "kind") val kind: String, // "SMS" or "MMS"
    @ColumnInfo(name = "status") val status: String, // PENDING, SENT, DELIVERED, FAILED, RETRY
    @ColumnInfo(name = "error") val error: String? = null,
    @ColumnInfo(name = "sub_id", defaultValue = "-1") val subId: Int = -1
)

@Entity(tableName = "retry_queue")
data class RetryItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sender: String,
    val body: String,
    val destination: String,
    val kind: String,
    val attempts: Int,
    val nextAttemptAt: Long,
    val createdAt: Long
)

@Entity(tableName = "health_event")
data class HealthEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val ok: Boolean,
    val issues: String // comma-separated codes
)
