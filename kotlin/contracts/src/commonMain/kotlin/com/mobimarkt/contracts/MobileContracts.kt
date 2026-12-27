package com.mobimarkt.contracts

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val MobileJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

@Serializable data class ApiError(val error: ErrorDetail)
@Serializable data class ErrorDetail(val code: String, val message: String)
@Serializable data class PairStart(val deviceName: String)
@Serializable data class PairDevice(val deviceCode: String, val userCode: String, val verificationUri: String, val expiresIn: Int, val interval: Int)
@Serializable data class PairPoll(val deviceCode: String)
@Serializable data class PairConfirm(val userCode: String, val workspaceId: String)
@Serializable data class MobileSessionToken(val accessToken: String, val expiresIn: Int)
@Serializable data class MobileDevice(val id: String, val name: String, val expiresAt: String)
@Serializable data class MobileProfile(val workspaceId: String, val workspaceName: String, val name: String, val role: String, val demo: Boolean, val scopes: List<String>)
@Serializable data class MobileProject(val id: String, val name: String, val android: String, val ios: String, val locale: String, val locales: List<String>, val revision: Int, val storeCount: Int)
@Serializable data class MobileListing(val locale: String, val title: String, val summary: String, val description: String, val notes: String, val revision: Int)
@Serializable data class ListingEdit(val description: String? = null, val summary: String? = null, val notes: String? = null)
@Serializable data class ReleaseNotesEdit(val notes: String)
@Serializable data class MobileTarget(val id: String, val store: String, val state: String, val note: String, val updatedAt: String)
@Serializable data class MobilePlan(val id: String, val hash: String, val approvingName: String, val expiresAt: String, val targets: List<MobileTarget>)
@Serializable data class MobileRelease(val id: String, val projectId: String, val projectName: String, val version: String, val notes: String, val createdAt: String, val revision: Int, val targets: List<MobileTarget>, val approvedPlan: MobilePlan? = null, val operationId: String? = null)
@Serializable data class MobileSubmit(val planId: String, val planHash: String, val targetIds: List<String>, val acknowledgeExcluded: Boolean = false)
@Serializable data class MobileOperation(val operationId: String, val releaseId: String, val status: String)
@Serializable data class MobileHealth(val status: String, val service: String, val demo: Boolean)
