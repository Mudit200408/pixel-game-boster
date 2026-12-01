package com.pixel.gamebooster.data.model

import com.google.gson.annotations.SerializedName

data class SessionDiagnosticReport(
    @SerializedName("logFileName") val logFileName: String,
    @SerializedName("logLastModified") val logLastModified: Long,
    @SerializedName("gamePackage") val gamePackage: String,
    @SerializedName("totalEvents") val totalEvents: Int,
    @SerializedName("networkDropCount") val networkDropCount: Int,
    @SerializedName("thermalWarningCount") val thermalWarningCount: Int,
    @SerializedName("lmkKillCount") val lmkKillCount: Int,
    @SerializedName("culprits") val culprits: List<CulpritAppSummary>,
)

data class CulpritAppSummary(
    @SerializedName("packageName") val packageName: String,
    @SerializedName("score") val score: Int,
    @SerializedName("relativeImpact") val relativeImpact: Float,
    @SerializedName("startCount") val startCount: Int,
    @SerializedName("jobCount") val jobCount: Int,
    @SerializedName("syncCount") val syncCount: Int,
    @SerializedName("alarmCount") val alarmCount: Int,
    @SerializedName("lmkKillCount") val lmkKillCount: Int,
)
