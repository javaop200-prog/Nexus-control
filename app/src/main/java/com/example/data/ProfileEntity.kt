package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "control_profiles")
data class ProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    val isBuiltIn: Boolean,
    val updatedAt: Long,
    val payloadJson: String
)
