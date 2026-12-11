package com.nursestore.inventory

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import kotlin.random.Random

class InventoryException(message: String) : Exception(message)

sealed interface CodeLookupResult {
    data class PersonalInvite(val invite: ClinicInvite) : CodeLookupResult
    data class ClinicJoin(val clinicId: String, val clinicName: String, val code: String) : CodeLookupResult
}

class FirestoreRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val clinicsRef = db.collection("clinics")
    private val codesRef = db.collection("clinic_codes")
    private val invitesRef = db.collection("clinic_invites")
    private val alertsRef = db.collection("clinic_alerts")

    private fun clinicDoc(clinicId: String) = clinicsRef.document(clinicId)
    private fun itemsRef(clinicId: String) = clinicDoc(clinicId).collection("inventory_items")
    private fun batchesRef(clinicId: String) = clinicDoc(clinicId).collection("inventory_batches")
    private fun txRef(clinicId: String) = clinicDoc(clinicId).collection("stock_transactions")
    private fun auditRef(clinicId: String) = clinicDoc(clinicId).collection("inventory_audit_logs")
    private fun authenticatedActorName(): String = auth.currentUser?.displayName?.trim()?.takeIf { it.isNotBlank() }
        ?: auth.currentUser?.email?.trim()?.takeIf { it.isNotBlank() }
        ?: "Authenticated user"
    private fun usersRef(clinicId: String) = clinicDoc(clinicId).collection("store_users")
    private fun membersRef(clinicId: String) = clinicDoc(clinicId).collection("members")

    private fun requireUserId(): String =
        auth.currentUser?.uid ?: throw InventoryException("Please sign in with Google to continue.")

    private suspend fun clinicMembers(clinicId: String): List<String> {
        val uid = requireUserId()
        val snap = clinicDoc(clinicId).get().await()
        val members = (snap.get("memberUids") as? List<*>)
            ?.mapNotNull { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }
            .orEmpty()
        return (listOf(uid) + members).distinct().take(50)
    }

    // ---- Clinic Discovery & Lifecycle ----------------------------------------

    fun observeMyClinics(): Flow<List<Clinic>> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) return flow { emit(emptyList()) }
        return clinicsRef.whereArrayContains("memberUids", uid)
            .snapshots()
            .map { snap ->
                snap.toObjects(Clinic::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedBy { it.name.lowercase() }
            }
            .catch { error ->
                val fs = unwrapFirestoreError(error)
                if (fs == null && error is CancellationException) throw error
                if (auth.currentUser != null) {
                    handleFirestoreError(fs ?: error, OperationType.LIST, "clinics")
                }
                throw (fs ?: error)
            }
    }

    fun observeIsClinicFirebaseAdmin(clinicId: String): Flow<Boolean> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || clinicId.isBlank()) return flow { emit(false) }
        return membersRef(clinicId).document(uid).snapshots()
            .map { it.getString("role") == UserRole.ADMIN }
            .catch { error ->
                val fs = unwrapFirestoreError(error)
                if (fs == null && error is CancellationException) throw error
                if (auth.currentUser != null) {
                    handleFirestoreError(fs ?: error, OperationType.GET, "clinics/$clinicId/members/$uid")
                }
                emit(false)
            }
    }

    fun observeClinicAlerts(): Flow<List<ClinicAlert>> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) return flow { emit(emptyList()) }
        return alertsRef.whereArrayContains("recipientUids", uid)
            .snapshots()
            .map { snap ->
                snap.toObjects(ClinicAlert::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .filter { uid !in it.dismissedByUids }
                    .sortedByDescending { it.createdAt ?: Timestamp(0, 0) }
            }
            .catch { error ->
                val fs = unwrapFirestoreError(error)
                if (fs == null && error is CancellationException) throw error
                if (auth.currentUser != null) {
                    handleFirestoreError(fs ?: error, OperationType.LIST, "clinic_alerts")
                }
                throw (fs ?: error)
            }
    }

    suspend fun dismissClinicAlert(alertId: String): Result<Unit> =
        guarded(OperationType.UPDATE, "clinic_alerts/$alertId") {
            val uid = requireUserId()
            require(alertId.isNotBlank()) { "Missing alert ID." }
            alertsRef.document(alertId).update(
                mapOf("dismissedByUids" to FieldValue.arrayUnion(uid))
            ).await()
            Unit
        }

    suspend fun createClinic(
        clinicName: String,
        adminName: String,
        adminPin: String,
    ): Result<Pair<Clinic, StoreUser>> = guarded(OperationType.CREATE, "clinics") {
        val uid = requireUserId()
        val cleanClinic = clinicName.trim()
        val cleanAdmin = adminName.trim()
        val cleanPin = adminPin.trim()
        require(cleanClinic.isNotEmpty() && cleanClinic.length <= 80) { "Enter a clinic name (1–80 characters)." }
        require(cleanAdmin.isNotEmpty() && cleanAdmin.length <= 80) { "Enter an admin name (1–80 characters)." }
        require(cleanPin.length == 6 && cleanPin.all(Char::isDigit)) { "Admin PIN must be 6 digits." }

        val joinCode = generateUniqueJoinCode()
        val clinicRef = clinicsRef.document()
        val clinicId = clinicRef.id
        val userRef = usersRef(clinicId).document()
        val pinHash = hashPin(cleanPin)

        val batch = db.batch()
        batch.set(
            clinicRef,
            mapOf(
                "name" to cleanClinic,
                "joinCode" to joinCode,
                "ownerUid" to uid,
                "memberUids" to listOf(uid),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        )
        batch.set(
            codesRef.document(joinCode),
            mapOf(
                "clinicId" to clinicId,
                "clinicName" to cleanClinic,
                "ownerUid" to uid,
                "createdAt" to FieldValue.serverTimestamp(),
            ),
        )
        batch.set(
            membersRef(clinicId).document(uid),
            mapOf(
                "uid" to uid,
                "role" to UserRole.ADMIN,
                "joinCode" to joinCode,
                "joinedAt" to FieldValue.serverTimestamp(),
            ),
        )
        batch.set(
            userRef,
            mapOf(
                "name" to cleanAdmin,
                "role" to UserRole.ADMIN,
                "pinHash" to pinHash,
                "active" to true,
                "clinicId" to clinicId,
                "memberUids" to listOf(uid),
                "createdByUid" to uid,
                "inviteCode" to "",
                "inviteStatus" to InviteStatus.ACCEPTED,
                "acceptedByUid" to uid,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        )
        batch.commit().await()

        val createdClinic = Clinic(
            id = clinicId,
            name = cleanClinic,
            joinCode = joinCode,
            ownerUid = uid,
            memberUids = listOf(uid),
        )
        val createdAdmin = StoreUser(
            id = userRef.id,
            name = cleanAdmin,
            role = UserRole.ADMIN,
            pinHash = pinHash,
            active = true,
            clinicId = clinicId,
            memberUids = listOf(uid),
            createdByUid = uid,
            inviteCode = "",
            inviteStatus = InviteStatus.ACCEPTED,
            acceptedByUid = uid,
        )
        createdClinic to createdAdmin
    }

    suspend fun lookupCode(rawCode: String): Result<CodeLookupResult> =
        guarded(OperationType.GET, "clinic_invites/$rawCode") {
            val uid = requireUserId()
            val code = rawCode.trim().uppercase().replace(Regex("[^A-Z0-9]"), "")
            require(code.length in 4..12) { "Enter a valid 4–12 character invite or clinic code." }

            val inviteSnap = invitesRef.document(code).get().await()
            if (inviteSnap.exists()) {
                val invite = inviteSnap.toObject(ClinicInvite::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: throw InventoryException("Invalid invite record.")
                if (invite.status == InviteStatus.ACCEPTED && invite.acceptedByUid.isNotBlank() && invite.acceptedByUid != uid) {
                    throw InventoryException("Invite code $code has already been accepted by another user.")
                }
                return@guarded CodeLookupResult.PersonalInvite(invite)
            }

            val codeSnap = codesRef.document(code).get().await()
            if (codeSnap.exists()) {
                val clinicId = codeSnap.getString("clinicId")
                    ?: throw InventoryException("Invalid clinic join code record.")
                val clinicName = codeSnap.getString("clinicName") ?: "Clinic"
                return@guarded CodeLookupResult.ClinicJoin(clinicId = clinicId, clinicName = clinicName, code = code)
            }

            throw InventoryException("No invite or clinic found for code $code.")
        }

    suspend fun acceptInvite(invite: ClinicInvite): Result<Clinic> =
        guarded(OperationType.WRITE, "clinic_invites/${invite.inviteCode}") {
            val uid = requireUserId()
            val clinicId = invite.clinicId
            val code = invite.inviteCode

            if (invite.status == InviteStatus.ACCEPTED && invite.acceptedByUid == uid) {
                val cSnap = runCatching { clinicDoc(clinicId).get().await() }.getOrNull()
                return@guarded cSnap?.toObject(Clinic::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: Clinic(id = clinicId, name = invite.clinicName, ownerUid = invite.ownerUid, memberUids = listOf(uid))
            }

            val batch = db.batch()
            batch.set(
                membersRef(clinicId).document(uid),
                mapOf(
                    "uid" to uid,
                    "role" to invite.role,
                    "joinCode" to code,
                    "joinedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.update(
                invitesRef.document(code),
                mapOf(
                    "status" to InviteStatus.ACCEPTED,
                    "acceptedByUid" to uid,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.update(
                clinicDoc(clinicId),
                mapOf(
                    "memberUids" to FieldValue.arrayUnion(uid),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.update(
                usersRef(clinicId).document(invite.storeUserId),
                mapOf(
                    "memberUids" to FieldValue.arrayUnion(uid),
                    "inviteStatus" to InviteStatus.ACCEPTED,
                    "acceptedByUid" to uid,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.commit().await()

            val cSnap = runCatching { clinicDoc(clinicId).get().await() }.getOrNull()
            cSnap?.toObject(Clinic::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: Clinic(id = clinicId, name = invite.clinicName, ownerUid = invite.ownerUid, memberUids = listOf(uid))
        }

    suspend fun joinClinicByCode(rawCode: String): Result<Clinic> =
        guarded(OperationType.WRITE, "clinic_codes/$rawCode") {
            val uid = requireUserId()
            val code = rawCode.trim().uppercase().replace(Regex("[^A-Z0-9]"), "")
            require(code.length in 4..12) { "Enter a valid clinic join code." }

            val codeSnap = codesRef.document(code).get().await()
            if (!codeSnap.exists()) {
                throw InventoryException("No clinic found for join code $code.")
            }
            val clinicId = codeSnap.getString("clinicId")
                ?: throw InventoryException("Invalid clinic join code record.")
            val clinicName = codeSnap.getString("clinicName") ?: "Clinic"

            val memberSnap = membersRef(clinicId).document(uid).get().await()
            if (memberSnap.exists()) {
                val cSnap = runCatching { clinicDoc(clinicId).get().await() }.getOrNull()
                return@guarded cSnap?.toObject(Clinic::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    ?: Clinic(id = clinicId, name = clinicName, joinCode = code, memberUids = listOf(uid))
            }

            val batch = db.batch()
            batch.set(
                membersRef(clinicId).document(uid),
                mapOf(
                    "uid" to uid,
                    "role" to UserRole.STAFF,
                    "joinCode" to code,
                    "joinedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.update(
                clinicDoc(clinicId),
                mapOf(
                    "memberUids" to FieldValue.arrayUnion(uid),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.commit().await()

            val cSnap = runCatching { clinicDoc(clinicId).get().await() }.getOrNull()
            cSnap?.toObject(Clinic::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: Clinic(
                    id = clinicId,
                    name = clinicName,
                    joinCode = code,
                    ownerUid = codeSnap.getString("ownerUid").orEmpty(),
                    memberUids = listOf(uid),
                )
        }

    /** Ensures all clinic documents include every joined device UID in memberUids. */
    suspend fun syncClinicMembers(clinicId: String, memberUids: List<String>) {
        if (clinicId.isBlank() || memberUids.isEmpty()) return
        val uid = auth.currentUser?.uid ?: return
        if (uid !in memberUids) return
        val targetSet = memberUids.toSet()

        runCatching {
            val userDocs = usersRef(clinicId).whereArrayContains("memberUids", uid).get().await().documents
            val itemDocs = itemsRef(clinicId).whereArrayContains("memberUids", uid).get().await().documents
            val batchDocs = batchesRef(clinicId).whereArrayContains("memberUids", uid).get().await().documents
            val txDocs = txRef(clinicId).whereArrayContains("memberUids", uid).get().await().documents

            val staleRefs = buildList {
                (userDocs + itemDocs + batchDocs + txDocs).forEach { doc ->
                    val current = (doc.get("memberUids") as? List<*>)?.mapNotNull { it as? String }?.toSet().orEmpty()
                    if (current != targetSet) add(doc.reference)
                }
            }
            staleRefs.chunked(8).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { ref -> batch.update(ref, "memberUids", memberUids.distinct().take(50)) }
                batch.commit().await()
            }
        }
    }

    suspend fun deleteClinic(clinic: Clinic, actorName: String = ""): Result<Unit> =
        guarded(OperationType.DELETE, "clinics/${clinic.id}") {
            val uid = requireUserId()
            val clinicId = clinic.id
            require(clinicId.isNotBlank()) { "Missing clinic ID." }

            val clinicSnap = clinicDoc(clinicId).get().await()
            if (!clinicSnap.exists()) return@guarded Unit

            val clinicName = (clinicSnap.getString("name") ?: clinic.name).trim().ifBlank { "Clinic" }.take(80)
            val joinCode = clinicSnap.getString("joinCode") ?: clinic.joinCode
            val memberUids = (clinicSnap.get("memberUids") as? List<*>)
                ?.mapNotNull { it as? String }
                .orEmpty()
                .ifEmpty { clinic.memberUids }

            clinicDoc(clinicId).update(
                mapOf("deleting" to true, "updatedAt" to FieldValue.serverTimestamp())
            ).await()

            try {
                val userDocs = usersRef(clinicId).whereArrayContains("memberUids", uid).get().await().documents
                val itemDocs = itemsRef(clinicId).whereArrayContains("memberUids", uid).get().await().documents
                val batchDocs = batchesRef(clinicId).whereArrayContains("memberUids", uid).get().await().documents
                val txDocs = txRef(clinicId).whereArrayContains("memberUids", uid).get().await().documents
                val auditDocs = auditRef(clinicId).get().await().documents

                val inviteRefs = userDocs
                    .mapNotNull { it.getString("inviteCode")?.trim()?.takeIf(String::isNotEmpty) }
                    .distinct()
                    .mapNotNull { code ->
                        val ref = invitesRef.document(code)
                        if (runCatching { ref.get().await().exists() }.getOrDefault(false)) ref else null
                    }

                val codeRef = joinCode.takeIf { it.isNotBlank() }?.let { code ->
                    val ref = codesRef.document(code)
                    if (runCatching { ref.get().await().exists() }.getOrDefault(false)) ref else null
                }

                val otherMemberRefs = memberUids
                    .filter { it != uid && it.isNotBlank() }
                    .distinct()
                    .mapNotNull { mUid ->
                        val ref = membersRef(clinicId).document(mUid)
                        if (runCatching { ref.get().await().exists() }.getOrDefault(false)) ref else null
                    }

                val preCleanupRefs = buildList {
                    addAll(itemDocs.map { it.reference })
                    addAll(batchDocs.map { it.reference })
                    addAll(txDocs.map { it.reference })
                    addAll(auditDocs.map { it.reference })
                    addAll(inviteRefs)
                    addAll(userDocs.map { it.reference })
                    codeRef?.let(::add)
                    addAll(otherMemberRefs)
                }

                preCleanupRefs.chunked(8).forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { ref -> batch.delete(ref) }
                    batch.commit().await()
                }

                val resolvedActorName = actorName.trim()
                    .ifBlank { auth.currentUser?.displayName?.trim().orEmpty() }
                    .ifBlank { auth.currentUser?.email?.trim().orEmpty() }
                    .ifBlank { "Clinic Admin" }
                    .take(100)
                val resolvedActorEmail = auth.currentUser?.email?.trim().orEmpty().take(200)
                val recipientUids = (memberUids + uid)
                    .map(String::trim)
                    .filter(String::isNotBlank)
                    .distinct()
                    .take(50)

                val finalBatch = db.batch()
                finalBatch.set(
                    alertsRef.document(),
                    mapOf(
                        "type" to AlertType.CLINIC_DELETED,
                        "clinicId" to clinicId,
                        "clinicName" to clinicName,
                        "actorUid" to uid,
                        "actorName" to resolvedActorName,
                        "actorEmail" to resolvedActorEmail,
                        "itemCount" to itemDocs.size,
                        "recipientUids" to recipientUids,
                        "dismissedByUids" to emptyList<String>(),
                        "createdAt" to FieldValue.serverTimestamp(),
                    ),
                )
                val selfMemberRef = membersRef(clinicId).document(uid)
                if (runCatching { selfMemberRef.get().await().exists() }.getOrDefault(false)) {
                    finalBatch.delete(selfMemberRef)
                }
                finalBatch.delete(clinicDoc(clinicId))
                finalBatch.commit().await()
                Unit
            } catch (e: Exception) {
                runCatching {
                    clinicDoc(clinicId).update(
                        mapOf("deleting" to false, "updatedAt" to FieldValue.serverTimestamp())
                    ).await()
                }
                throw e
            }
        }

    private suspend fun generateUniqueJoinCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        repeat(20) {
            val code = buildString { repeat(6) { append(alphabet[Random.nextInt(alphabet.length)]) } }
            val codeExists = runCatching { codesRef.document(code).get().await().exists() }.getOrDefault(false)
            val inviteExists = runCatching { invitesRef.document(code).get().await().exists() }.getOrDefault(false)
            if (!codeExists && !inviteExists) return code
        }
        return "CLN" + Random.nextInt(1000, 9999)
    }

    // ---- Clinic-Scoped Real-Time Listeners -----------------------------------

    fun observeItems(clinicId: String): Flow<List<InventoryItem>> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || clinicId.isBlank()) return flow { emit(emptyList()) }
        return itemsRef(clinicId)
            .whereArrayContains("memberUids", uid)
            .snapshots()
            .map { snap ->
                snap.toObjects(InventoryItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            }
            .catch { error ->
                val fs = unwrapFirestoreError(error)
                if (fs == null && error is CancellationException) throw error
                if (auth.currentUser != null) {
                    handleFirestoreError(fs ?: error, OperationType.LIST, "clinics/$clinicId/inventory_items")
                }
                throw (fs ?: error)
            }
    }

    fun observeBatches(clinicId: String): Flow<List<InventoryBatch>> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || clinicId.isBlank()) return flow { emit(emptyList()) }
        return batchesRef(clinicId)
            .whereArrayContains("memberUids", uid)
            .snapshots()
            .map { snap ->
                snap.toObjects(InventoryBatch::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedWith(
                        compareBy<InventoryBatch>(
                            { it.effectiveExpiryDate.ifBlank { "9999-12-31" } },
                            { it.dateReceived.ifBlank { "9999-12-31" } },
                            { it.batchNumber.lowercase() },
                        )
                    )
            }
            .catch { error ->
                val fs = unwrapFirestoreError(error)
                if (fs == null && error is CancellationException) throw error
                if (auth.currentUser != null) {
                    handleFirestoreError(fs ?: error, OperationType.LIST, "clinics/$clinicId/inventory_batches")
                }
                throw (fs ?: error)
            }
    }

    fun observeTransactions(clinicId: String): Flow<List<StockTransaction>> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || clinicId.isBlank()) return flow { emit(emptyList()) }
        return txRef(clinicId)
            .whereArrayContains("memberUids", uid)
            .snapshots()
            .map { snap ->
                snap.toObjects(StockTransaction::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedByDescending { it.timestamp ?: Timestamp(0, 0) }
                    .take(500)
            }
            .catch { error ->
                val fs = unwrapFirestoreError(error)
                if (fs == null && error is CancellationException) throw error
                if (auth.currentUser != null) {
                    handleFirestoreError(fs ?: error, OperationType.LIST, "clinics/$clinicId/stock_transactions")
                }
                throw (fs ?: error)
            }
    }

    fun observeAuditLogs(clinicId: String): Flow<List<InventoryAuditLog>> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || clinicId.isBlank()) return flow { emit(emptyList()) }
        return auditRef(clinicId)
            .snapshots()
            .map { snap ->
                snap.toObjects(InventoryAuditLog::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedByDescending { it.timestamp ?: Timestamp(0, 0) }
                    .take(1000)
            }
            .catch { error ->
                val fs = unwrapFirestoreError(error)
                if (fs == null && error is CancellationException) throw error
                if (auth.currentUser != null) {
                    handleFirestoreError(fs ?: error, OperationType.LIST, "clinics/$clinicId/inventory_audit_logs")
                }
                throw (fs ?: error)
            }
    }

    fun observeStoreUsers(clinicId: String): Flow<List<StoreUser>> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || clinicId.isBlank()) return flow { emit(emptyList()) }
        return usersRef(clinicId)
            .whereArrayContains("memberUids", uid)
            .snapshots()
            .map { snap ->
                snap.toObjects(StoreUser::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    .sortedWith(compareByDescending<StoreUser> { it.role == UserRole.ADMIN }.thenBy { it.name.lowercase() })
            }
            .catch { error ->
                val fs = unwrapFirestoreError(error)
                if (fs == null && error is CancellationException) throw error
                if (auth.currentUser != null) {
                    handleFirestoreError(fs ?: error, OperationType.LIST, "clinics/$clinicId/store_users")
                }
                throw (fs ?: error)
            }
    }

    // ---- Store Users & PIN Management (Clinic-Scoped) ------------------------

    suspend fun createStoreUser(
        clinicId: String,
        clinicName: String,
        name: String,
        role: String,
        pin: String,
    ): Result<StoreUser> = guarded(OperationType.CREATE, "clinics/$clinicId/store_users") {
        val uid = requireUserId()
        val cleanName = name.trim()
        val cleanPin = pin.trim()
        require(cleanName.isNotEmpty() && cleanName.length <= 80) { "Enter a name (1–80 characters)." }
        require(role == UserRole.ADMIN || role == UserRole.STAFF) { "Invalid role." }
        require(cleanPin.length == 6 && cleanPin.all(Char::isDigit)) { "PIN must be 6 digits." }

        val pinHash = hashPin(cleanPin)
        val existingUsers = usersRef(clinicId).whereArrayContains("memberUids", uid).get().await()
            .toObjects(StoreUser::class.java)
        val duplicate = existingUsers.firstOrNull { it.active && it.pinHash == pinHash }
        if (duplicate != null) {
            throw InventoryException("That PIN is already assigned to ${duplicate.name}.")
        }

        val members = clinicMembers(clinicId)
        val inviteCode = generateUniqueJoinCode()
        val ref = usersRef(clinicId).document()

        val batch = db.batch()
        batch.set(
            ref,
            mapOf(
                "name" to cleanName,
                "role" to role,
                "pinHash" to pinHash,
                "active" to true,
                "clinicId" to clinicId,
                "memberUids" to members,
                "createdByUid" to uid,
                "inviteCode" to inviteCode,
                "inviteStatus" to InviteStatus.PENDING,
                "acceptedByUid" to "",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        )
        batch.set(
            invitesRef.document(inviteCode),
            mapOf(
                "inviteCode" to inviteCode,
                "clinicId" to clinicId,
                "clinicName" to clinicName.trim().ifBlank { "Clinic" },
                "storeUserId" to ref.id,
                "staffName" to cleanName,
                "role" to role,
                "ownerUid" to uid,
                "status" to InviteStatus.PENDING,
                "acceptedByUid" to "",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        )
        batch.commit().await()

        StoreUser(
            id = ref.id,
            name = cleanName,
            role = role,
            pinHash = pinHash,
            active = true,
            clinicId = clinicId,
            memberUids = members,
            createdByUid = uid,
            inviteCode = inviteCode,
            inviteStatus = InviteStatus.PENDING,
            acceptedByUid = "",
        )
    }

    suspend fun regenerateUserInvite(
        clinicId: String,
        clinicName: String,
        user: StoreUser,
    ): Result<String> = guarded(OperationType.UPDATE, "clinics/$clinicId/store_users/${user.id}") {
        val uid = requireUserId()
        require(user.id.isNotBlank()) { "Missing user ID." }

        val newCode = generateUniqueJoinCode()
        val oldInviteExists = user.inviteCode.isNotBlank() &&
            runCatching { invitesRef.document(user.inviteCode).get().await().exists() }.getOrDefault(false)

        val batch = db.batch()
        if (oldInviteExists) {
            batch.delete(invitesRef.document(user.inviteCode))
        }
        batch.update(
            usersRef(clinicId).document(user.id),
            mapOf(
                "inviteCode" to newCode,
                "inviteStatus" to InviteStatus.PENDING,
                "acceptedByUid" to "",
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        )
        batch.set(
            invitesRef.document(newCode),
            mapOf(
                "inviteCode" to newCode,
                "clinicId" to clinicId,
                "clinicName" to clinicName.trim().ifBlank { "Clinic" },
                "storeUserId" to user.id,
                "staffName" to user.name,
                "role" to user.role,
                "ownerUid" to uid,
                "status" to InviteStatus.PENDING,
                "acceptedByUid" to "",
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        )
        batch.commit().await()
        newCode
    }

    suspend fun updateStoreUser(
        clinicId: String,
        userId: String,
        name: String,
        role: String,
        newPin: String?,
        active: Boolean,
        inviteCode: String = "",
    ): Result<Unit> = guarded(OperationType.UPDATE, "clinics/$clinicId/store_users/$userId") {
        val uid = requireUserId()
        require(userId.isNotBlank()) { "Missing user ID." }
        val cleanName = name.trim()
        require(cleanName.isNotEmpty() && cleanName.length <= 80) { "Enter a name (1–80 characters)." }
        require(role == UserRole.ADMIN || role == UserRole.STAFF) { "Invalid role." }

        val updates = mutableMapOf<String, Any>(
            "name" to cleanName,
            "role" to role,
            "active" to active,
            "updatedAt" to FieldValue.serverTimestamp(),
        )

        if (!newPin.isNullOrBlank()) {
            val cleanPin = newPin.trim()
            require(cleanPin.length == 6 && cleanPin.all(Char::isDigit)) { "PIN must be 6 digits." }
            val pinHash = hashPin(cleanPin)
            val existingUsers = usersRef(clinicId).whereArrayContains("memberUids", uid).get().await()
                .toObjects(StoreUser::class.java)
            val clash = existingUsers.firstOrNull { it.active && it.id != userId && it.pinHash == pinHash }
            if (clash != null) {
                throw InventoryException("That PIN is already assigned to ${clash.name}.")
            }
            updates["pinHash"] = pinHash
        }

        val inviteExists = inviteCode.isNotBlank() &&
            runCatching { invitesRef.document(inviteCode).get().await().exists() }.getOrDefault(false)

        val targetSnap = usersRef(clinicId).document(userId).get().await()
        val revokedUid = targetSnap.getString("acceptedByUid").orEmpty()
        var shouldRevokeDevice = false
        var memberDocExists = false
        if (!active && revokedUid.isNotBlank() && revokedUid != uid) {
            val clinicSnap = runCatching { clinicDoc(clinicId).get().await() }.getOrNull()
            val ownerUid = clinicSnap?.getString("ownerUid").orEmpty()
            val otherActiveWithSameUid = usersRef(clinicId)
                .whereArrayContains("memberUids", uid)
                .get().await()
                .toObjects(StoreUser::class.java)
                .any { it.id != userId && it.active && it.acceptedByUid == revokedUid }
            if (revokedUid != ownerUid && !otherActiveWithSameUid) {
                shouldRevokeDevice = true
                memberDocExists = runCatching { membersRef(clinicId).document(revokedUid).get().await().exists() }
                    .getOrDefault(false)
            }
        }

        val batch = db.batch()
        batch.update(usersRef(clinicId).document(userId), updates)
        if (inviteExists) {
            batch.update(
                invitesRef.document(inviteCode),
                mapOf(
                    "staffName" to cleanName,
                    "role" to role,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
        }
        if (shouldRevokeDevice) {
            batch.update(
                clinicDoc(clinicId),
                mapOf(
                    "memberUids" to FieldValue.arrayRemove(revokedUid),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            if (memberDocExists) {
                batch.delete(membersRef(clinicId).document(revokedUid))
            }
        }
        batch.commit().await()
        Unit
    }

    suspend fun transferClinicAdmin(
        clinicId: String,
        targetUser: StoreUser,
        outgoingUserId: String?,
        leaveClinicAfterTransfer: Boolean,
    ): Result<Boolean> = guarded(OperationType.UPDATE, "clinics/$clinicId") {
        val uid = requireUserId()
        require(targetUser.id.isNotBlank() && targetUser.active) { "Select an active staff user." }

        val targetUid = targetUser.acceptedByUid.trim()
        val hasOwnDevice = targetUid.isNotBlank() && targetUid != uid
        val targetMemberExists = hasOwnDevice &&
            runCatching { membersRef(clinicId).document(targetUid).get().await().exists() }.getOrDefault(false)

        if (leaveClinicAfterTransfer && !targetMemberExists) {
            throw InventoryException(
                "${targetUser.name} must accept their invite on their own device before you can leave this clinic."
            )
        }

        val clinicSnap = clinicDoc(clinicId).get().await()
        val existingMembers = (clinicSnap.get("memberUids") as? List<*>)
            ?.mapNotNull { it as? String }
            .orEmpty()
        val targetInviteExists = targetUser.inviteCode.isNotBlank() &&
            runCatching { invitesRef.document(targetUser.inviteCode).get().await().exists() }.getOrDefault(false)
        val selfMemberExists = runCatching { membersRef(clinicId).document(uid).get().await().exists() }.getOrDefault(false)

        val batch = db.batch()
        if (targetInviteExists) {
            batch.update(
                invitesRef.document(targetUser.inviteCode),
                mapOf(
                    "role" to UserRole.ADMIN,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
        }

        if (targetMemberExists) {
            batch.update(membersRef(clinicId).document(targetUid), mapOf("role" to UserRole.ADMIN))

            if (leaveClinicAfterTransfer) {
                val remainingMembers = (existingMembers.filter { it != uid } + targetUid).distinct()
                batch.update(
                    usersRef(clinicId).document(targetUser.id),
                    mapOf(
                        "role" to UserRole.ADMIN,
                        "memberUids" to remainingMembers,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
                batch.update(
                    clinicDoc(clinicId),
                    mapOf(
                        "ownerUid" to targetUid,
                        "memberUids" to remainingMembers,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
                if (selfMemberExists) {
                    batch.delete(membersRef(clinicId).document(uid))
                }
                if (!outgoingUserId.isNullOrBlank() && outgoingUserId != targetUser.id) {
                    batch.update(
                        usersRef(clinicId).document(outgoingUserId),
                        mapOf(
                            "role" to UserRole.STAFF,
                            "active" to false,
                            "memberUids" to remainingMembers,
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                }
            } else {
                batch.update(
                    usersRef(clinicId).document(targetUser.id),
                    mapOf(
                        "role" to UserRole.ADMIN,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
                batch.update(
                    clinicDoc(clinicId),
                    mapOf(
                        "ownerUid" to targetUid,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
                if (selfMemberExists) {
                    batch.update(membersRef(clinicId).document(uid), mapOf("role" to UserRole.STAFF))
                }
                if (!outgoingUserId.isNullOrBlank() && outgoingUserId != targetUser.id) {
                    batch.update(
                        usersRef(clinicId).document(outgoingUserId),
                        mapOf(
                            "role" to UserRole.STAFF,
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                }
            }
        } else {
            batch.update(
                usersRef(clinicId).document(targetUser.id),
                mapOf(
                    "role" to UserRole.ADMIN,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            if (!outgoingUserId.isNullOrBlank() && outgoingUserId != targetUser.id) {
                batch.update(
                    usersRef(clinicId).document(outgoingUserId),
                    mapOf(
                        "role" to UserRole.STAFF,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                )
            }
        }

        batch.commit().await()
        leaveClinicAfterTransfer && targetMemberExists
    }

    // ---- Reads (Clinic-Scoped) -----------------------------------------------

    suspend fun getItem(clinicId: String, code: String): InventoryItem? {
        requireUserId()
        val id = docIdFor(code)
        val d = itemsRef(clinicId).document(id).get().await()
        return if (d.exists()) {
            d.toObject(InventoryItem::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        } else null
    }

    suspend fun allTransactions(clinicId: String): List<StockTransaction> {
        val uid = requireUserId()
        return txRef(clinicId)
            .whereArrayContains("memberUids", uid)
            .get()
            .await()
            .toObjects(StockTransaction::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            .sortedByDescending { it.timestamp ?: Timestamp(0, 0) }
    }

    // ---- Writes: items (Clinic-Scoped) ---------------------------------------

    suspend fun createItem(
        clinicId: String,
        item: InventoryItem,
        bestBeforeDate: String = "",
        dateReceived: String = LocalDate.now().toString(),
    ): Result<Unit> =
        guarded(OperationType.CREATE, "clinics/$clinicId/inventory_items/${docIdFor(item.itemCode)}") {
            val members = clinicMembers(clinicId)
            val itemId = docIdFor(item.itemCode)
            val ref = itemsRef(clinicId).document(itemId)
            val effectiveExpiry = item.expiryDate.ifBlank { bestBeforeDate }.trim().take(20)
            val normalizedItem = item.copy(
                itemCode = item.itemCode.trim().ifBlank { "ITEM" }.take(128),
                name = item.name.trim().ifBlank { "Unnamed item" }.take(200),
                expiryDate = effectiveExpiry,
            )
            val shouldCreateInitialBatch = normalizedItem.currentStock > 0 ||
                normalizedItem.batchNumber.isNotBlank() ||
                normalizedItem.expiryDate.isNotBlank() ||
                normalizedItem.mfgDate.isNotBlank() ||
                bestBeforeDate.isNotBlank()
            val batchRef = batchesRef(clinicId).document()
            val openingTxRef = txRef(clinicId).document()
            val openingAuditRef = auditRef(clinicId).document(openingTxRef.id)

            db.runTransaction { t ->
                if (t.get(ref).exists()) {
                    throw InventoryException("An item with code ${item.itemCode} already exists in this clinic.")
                }
                t.set(ref, normalizedItem.copy(lastStockOperationId = openingTxRef.id).toMap(clinicId, members))
                if (shouldCreateInitialBatch) {
                    val initialBatch = InventoryBatch(
                        id = batchRef.id,
                        itemId = itemId,
                        itemCode = normalizedItem.itemCode,
                        batchNumber = normalizedItem.batchNumber.trim(),
                        mfgDate = normalizedItem.mfgDate.trim(),
                        expiryDate = normalizedItem.expiryDate.trim(),
                        bestBeforeDate = bestBeforeDate.trim(),
                        quantity = normalizedItem.currentStock.coerceIn(0, 10_000_000),
                        dateReceived = dateReceived.trim().ifBlank { LocalDate.now().toString() },
                    )
                    t.set(batchRef, initialBatch.toCreateMap(clinicId, members, openingTxRef.id))
                }
                val initialQty = normalizedItem.currentStock.coerceIn(0, 10_000_000)
                if (initialQty > 0) {
                    t.set(openingTxRef, mapOf(
                        "itemId" to itemId, "itemCode" to normalizedItem.itemCode.take(128),
                        "itemName" to normalizedItem.name.take(200), "type" to TxType.IN,
                        "auditOperationId" to openingTxRef.id,
                        "quantity" to initialQty, "staffName" to "Opening balance",
                        "staffUserId" to "", "staffRole" to "", "wardOrSupplier" to "Initial stock",
                        "clinicId" to clinicId, "memberUids" to members,
                        "timestamp" to FieldValue.serverTimestamp(), "notes" to "Opening balance at item creation",
                    ))
                }
                t.set(openingAuditRef, mapOf(
                    "operationId" to openingTxRef.id,
                    "operation" to if (initialQty > 0) "OPENING_BALANCE" else "ITEM_CREATED",
                    "itemId" to itemId, "itemCode" to normalizedItem.itemCode.take(128),
                    "itemName" to normalizedItem.name.take(200),
                    "batchIds" to if (shouldCreateInitialBatch) listOf(batchRef.id) else emptyList<String>(),
                    "batchMovements" to if (shouldCreateInitialBatch) listOf(mapOf(
                        "batchId" to batchRef.id, "batchNumber" to normalizedItem.batchNumber.take(80),
                        "quantityBefore" to 0, "quantityAfter" to initialQty,
                        "quantityChanged" to initialQty, "changeType" to "OPENING_BALANCE",
                    )) else emptyList<Map<String, Any>>(),
                    "itemStockBefore" to 0, "itemStockAfter" to initialQty,
                    "quantityChanged" to initialQty,
                    "oldValues" to emptyMap<String, Any>(),
                    "newValues" to mapOf("name" to normalizedItem.name, "unitOfMeasure" to normalizedItem.unitOfMeasure),
                    "actorFirebaseUid" to requireUserId(), "staffName" to authenticatedActorName().take(100),
                    "staffUserId" to "", "staffRole" to "",
                    "reason" to "Item created", "clinicId" to clinicId, "memberUids" to members,
                    "timestamp" to FieldValue.serverTimestamp(),
                ))
                Unit
            }.await()
        }

    suspend fun updateItem(
        clinicId: String,
        item: InventoryItem,
        includeDiscontinued: Boolean = false,
    ): Result<Unit> =
        guarded(OperationType.UPDATE, "clinics/$clinicId/inventory_items/${item.id}") {
            val members = clinicMembers(clinicId)
            val updates = mutableMapOf<String, Any>(
                "barcode" to item.barcode.trim().take(128),
                "name" to item.name.trim().ifBlank { "Unnamed item" }.take(200),
                "brand" to item.brand.trim().take(120),
                "description" to item.description.trim().take(500),
                "packageSize" to item.packageSize.trim().take(80),
                "category" to item.category.trim().ifBlank { "Consumables" }.take(80),
                "unitOfMeasure" to item.unitOfMeasure.trim().ifBlank { "Pieces" }.take(40),
                "reorderLevel" to item.reorderLevel.coerceIn(0, 10_000_000),
                "batchNumber" to item.batchNumber.trim().take(80),
                "mfgDate" to item.mfgDate.trim().take(20),
                "expiryDate" to item.expiryDate.trim().take(20),
                "memberUids" to members,
                "lastUpdated" to FieldValue.serverTimestamp(),
            )
            if (includeDiscontinued) {
                updates["discontinued"] = item.discontinued
            }
            val itemRef = itemsRef(clinicId).document(item.id)
            val auditLog = auditRef(clinicId).document()
            val actorUid = requireUserId()
            db.runTransaction { t ->
                val before = t.get(itemRef)
                if (!before.exists()) throw InventoryException("This item no longer exists.")
                val oldValues = mapOf<String, Any>(
                    "barcode" to before.getString("barcode").orEmpty(),
                    "name" to before.getString("name").orEmpty(),
                    "brand" to before.getString("brand").orEmpty(),
                    "description" to before.getString("description").orEmpty(),
                    "packageSize" to before.getString("packageSize").orEmpty(),
                    "category" to before.getString("category").orEmpty(),
                    "unitOfMeasure" to before.getString("unitOfMeasure").orEmpty(),
                    "reorderLevel" to (before.getLong("reorderLevel") ?: 0L).toInt(),
                    "batchNumber" to before.getString("batchNumber").orEmpty(),
                    "mfgDate" to before.getString("mfgDate").orEmpty(),
                    "expiryDate" to before.getString("expiryDate").orEmpty(),
                    "discontinued" to (before.getBoolean("discontinued") ?: false),
                )
                val newValues = mapOf<String, Any>(
                    "barcode" to updates["barcode"].toString(),
                    "name" to updates["name"].toString(),
                    "brand" to updates["brand"].toString(),
                    "description" to updates["description"].toString(),
                    "packageSize" to updates["packageSize"].toString(),
                    "category" to updates["category"].toString(),
                    "unitOfMeasure" to updates["unitOfMeasure"].toString(),
                    "reorderLevel" to (updates["reorderLevel"] as Int),
                    "batchNumber" to updates["batchNumber"].toString(),
                    "mfgDate" to updates["mfgDate"].toString(),
                    "expiryDate" to updates["expiryDate"].toString(),
                    "discontinued" to (updates["discontinued"] as? Boolean ?: (before.getBoolean("discontinued") ?: false)),
                )
                t.update(itemRef, updates)
                t.set(auditLog, mapOf(
                    "operationId" to auditLog.id, "operation" to "ITEM_UPDATED",
                    "itemId" to item.id, "itemCode" to item.itemCode.take(128),
                    "itemName" to updates["name"].toString(), "batchIds" to emptyList<String>(), "batchMovements" to emptyList<Map<String, Any>>(),
                    "itemStockBefore" to (before.getLong("currentStock") ?: 0L).toInt(),
                    "itemStockAfter" to (before.getLong("currentStock") ?: 0L).toInt(),
                    "quantityChanged" to 0, "oldValues" to oldValues, "newValues" to newValues,
                    "actorFirebaseUid" to actorUid, "staffName" to authenticatedActorName().take(100),
                    "staffUserId" to "", "staffRole" to "", "reason" to "Item details updated",
                    "clinicId" to clinicId, "memberUids" to members,
                    "timestamp" to FieldValue.serverTimestamp(),
                ))
                Unit
            }.await()
            Unit
        }

    suspend fun updateItemDiscontinued(
        clinicId: String,
        itemId: String,
        discontinued: Boolean,
    ): Result<Unit> =
        guarded(OperationType.UPDATE, "clinics/$clinicId/inventory_items/$itemId") {
            val members = clinicMembers(clinicId)
            val actorUid = requireUserId()
            val itemRef = itemsRef(clinicId).document(itemId)
            val auditLog = auditRef(clinicId).document()
            db.runTransaction { t ->
                val before = t.get(itemRef)
                if (!before.exists()) throw InventoryException("This item no longer exists.")
                t.update(itemRef, mapOf(
                    "discontinued" to discontinued,
                    "memberUids" to members,
                    "lastUpdated" to FieldValue.serverTimestamp(),
                ))
                t.set(auditLog, mapOf(
                    "operationId" to auditLog.id, "operation" to "ITEM_UPDATED",
                    "itemId" to itemId, "itemCode" to before.getString("itemCode").orEmpty(),
                    "itemName" to before.getString("name").orEmpty(), "batchIds" to emptyList<String>(), "batchMovements" to emptyList<Map<String, Any>>(),
                    "itemStockBefore" to (before.getLong("currentStock") ?: 0L).toInt(),
                    "itemStockAfter" to (before.getLong("currentStock") ?: 0L).toInt(),
                    "quantityChanged" to 0,
                    "oldValues" to mapOf("discontinued" to (before.getBoolean("discontinued") ?: false)),
                    "newValues" to mapOf("discontinued" to discontinued),
                    "actorFirebaseUid" to actorUid, "staffName" to authenticatedActorName().take(100),
                    "staffUserId" to "", "staffRole" to "", "reason" to "Discontinued status changed",
                    "clinicId" to clinicId, "memberUids" to members,
                    "timestamp" to FieldValue.serverTimestamp(),
                ))
                Unit
            }.await()
            Unit
        }

    suspend fun updateItemBarcode(clinicId: String, itemId: String, barcode: String): Result<Unit> =
        guarded(OperationType.UPDATE, "clinics/$clinicId/inventory_items/$itemId") {
            val members = clinicMembers(clinicId)
            val actorUid = requireUserId()
            val cleanBarcode = barcode.trim().take(128)
            val itemRef = itemsRef(clinicId).document(itemId)
            val auditLog = auditRef(clinicId).document()
            db.runTransaction { t ->
                val before = t.get(itemRef)
                if (!before.exists()) throw InventoryException("This item no longer exists.")
                t.update(itemRef, mapOf(
                    "barcode" to cleanBarcode,
                    "memberUids" to members,
                    "lastUpdated" to FieldValue.serverTimestamp(),
                ))
                t.set(auditLog, mapOf(
                    "operationId" to auditLog.id, "operation" to "ITEM_UPDATED",
                    "itemId" to itemId, "itemCode" to before.getString("itemCode").orEmpty(),
                    "itemName" to before.getString("name").orEmpty(), "batchIds" to emptyList<String>(), "batchMovements" to emptyList<Map<String, Any>>(),
                    "itemStockBefore" to (before.getLong("currentStock") ?: 0L).toInt(),
                    "itemStockAfter" to (before.getLong("currentStock") ?: 0L).toInt(),
                    "quantityChanged" to 0,
                    "oldValues" to mapOf("barcode" to before.getString("barcode").orEmpty()),
                    "newValues" to mapOf("barcode" to cleanBarcode),
                    "actorFirebaseUid" to actorUid, "staffName" to authenticatedActorName().take(100),
                    "staffUserId" to "", "staffRole" to "", "reason" to "Product barcode updated",
                    "clinicId" to clinicId, "memberUids" to members,
                    "timestamp" to FieldValue.serverTimestamp(),
                ))
                Unit
            }.await()
            Unit
        }

    suspend fun importItems(clinicId: String, list: List<InventoryItem>): Result<Int> =
        guarded(OperationType.WRITE, "clinics/$clinicId/inventory_items") {
            val members = clinicMembers(clinicId)
            val ids = list.map { docIdFor(it.itemCode) }
            if (ids.distinct().size != ids.size) {
                throw InventoryException("The import contains duplicate item codes. Correct the CSV and try again.")
            }
            val existingCodes = mutableListOf<String>()
            ids.forEachIndexed { index, id ->
                if (itemsRef(clinicId).document(id).get().await().exists()) {
                    existingCodes += list[index].itemCode
                }
            }
            if (existingCodes.isNotEmpty()) {
                throw InventoryException(
                    "Import cancelled. These item codes already exist: ${existingCodes.take(8).joinToString(", ")}" +
                        if (existingCodes.size > 8) " and ${existingCodes.size - 8} more." else "."
                )
            }

            // Imports are create-only: existing stock must never be silently overwritten.
            // Each item, its opening batch, movement history and audit event commit atomically.
            list.forEach { item ->
                val itemId = docIdFor(item.itemCode)
                val itemRef = itemsRef(clinicId).document(itemId)
                val batchRef = batchesRef(clinicId).document()
                val txRef = txRef(clinicId).document()
                val auditLogRef = auditRef(clinicId).document(txRef.id)
                val shouldCreateBatch = item.currentStock > 0 || item.batchNumber.isNotBlank() ||
                    item.expiryDate.isNotBlank() || item.mfgDate.isNotBlank()

                db.runTransaction { t ->
                    if (t.get(itemRef).exists()) {
                        throw InventoryException("Import stopped: item code ${item.itemCode} already exists. Existing stock was not changed. Import new items separately and use Stock IN or an approved adjustment for existing items.")
                    }
                    t.set(itemRef, item.copy(lastStockOperationId = txRef.id).toMap(clinicId, members))
                    if (shouldCreateBatch) {
                        val batch = InventoryBatch(
                            id = batchRef.id, itemId = itemId, itemCode = item.itemCode,
                            batchNumber = item.batchNumber, mfgDate = item.mfgDate,
                            expiryDate = item.expiryDate, quantity = item.currentStock.coerceIn(0, 10_000_000),
                            dateReceived = LocalDate.now().toString(),
                        )
                        t.set(batchRef, batch.toCreateMap(clinicId, members, txRef.id))
                    }
                    val initialQty = item.currentStock.coerceIn(0, 10_000_000)
                    if (initialQty > 0) {
                        t.set(txRef, mapOf(
                            "itemId" to itemId, "itemCode" to item.itemCode.take(128),
                            "itemName" to item.name.take(200), "type" to TxType.IN,
                            "auditOperationId" to txRef.id,
                            "quantity" to initialQty, "staffName" to "CSV Import",
                            "staffUserId" to "", "staffRole" to "", "wardOrSupplier" to "CSV Import",
                            "clinicId" to clinicId, "memberUids" to members,
                            "timestamp" to FieldValue.serverTimestamp(), "notes" to "Opening balance imported from CSV",
                        ))
                    }
                    t.set(auditLogRef, mapOf(
                        "operationId" to txRef.id, "operation" to "CSV_IMPORT",
                        "itemId" to itemId, "itemCode" to item.itemCode.take(128),
                        "itemName" to item.name.take(200),
                        "batchIds" to if (shouldCreateBatch) listOf(batchRef.id) else emptyList<String>(),
                        "batchMovements" to if (shouldCreateBatch) listOf(mapOf(
                            "batchId" to batchRef.id, "batchNumber" to item.batchNumber.take(80),
                            "quantityBefore" to 0, "quantityAfter" to initialQty,
                            "quantityChanged" to initialQty, "changeType" to "CSV_IMPORT",
                        )) else emptyList<Map<String, Any>>(),
                        "itemStockBefore" to 0, "itemStockAfter" to initialQty,
                        "quantityChanged" to initialQty, "oldValues" to emptyMap<String, Any>(),
                        "newValues" to mapOf("name" to item.name, "unitOfMeasure" to item.unitOfMeasure),
                        "actorFirebaseUid" to requireUserId(), "staffName" to "CSV Import",
                        "staffUserId" to "", "staffRole" to "", "reason" to "New item imported from CSV",
                        "clinicId" to clinicId, "memberUids" to members,
                        "timestamp" to FieldValue.serverTimestamp(),
                    ))
                    Unit
                }.await()
            }
            list.size
        }

    suspend fun seedSamples(clinicId: String): Result<Int> {
        val today = LocalDate.now()
        val samples = listOf(
            InventoryItem(
                itemCode = "CS-IV-001", barcode = "8901234500012", name = "20G IV Cannula", category = "Consumables",
                unitOfMeasure = "Pieces", currentStock = 240, reorderLevel = 100, batchNumber = "CN2406A",
                expiryDate = today.plusMonths(14).toString(),
            ),
            InventoryItem(
                itemCode = "CS-PPE-002", barcode = "8901234500029", name = "Nitrile Examination Gloves, M", category = "PPE",
                unitOfMeasure = "Boxes", currentStock = 18, reorderLevel = 20, batchNumber = "GL-8841",
                expiryDate = today.plusMonths(22).toString(),
            ),
            InventoryItem(
                itemCode = "CS-IVF-003", barcode = "8901234500036", name = "0.9% Sodium Chloride 500 ml", category = "IV Fluids",
                unitOfMeasure = "Bottles", currentStock = 64, reorderLevel = 40, batchNumber = "NS5002",
                expiryDate = today.plusMonths(9).toString(),
            ),
            InventoryItem(
                itemCode = "CS-DRS-004", barcode = "8901234500043", name = "Sterile Gauze Swab 10 x 10 cm", category = "Dressing",
                unitOfMeasure = "Packs", currentStock = 35, reorderLevel = 30, batchNumber = "GZ-1207",
                expiryDate = today.plusDays(20).toString(),
            ),
            InventoryItem(
                itemCode = "CS-EQP-005", barcode = "8901234500050", name = "Digital Thermometer", category = "Equipment",
                unitOfMeasure = "Pieces", currentStock = 6, reorderLevel = 2,
            ),
        )
        return importItems(clinicId, samples)
    }

    // ---- Writes: stock movement (atomic, Clinic-Scoped) ----------------------

    suspend fun receiveSmartBatch(
        clinicId: String,
        itemId: String,
        quantity: Int,
        batchNumber: String,
        mfgDate: String,
        expiryDate: String,
        bestBeforeDate: String,
        dateReceived: String,
        optionalBarcodeToLink: String = "",
        staffName: String,
        staffUserId: String,
        staffRole: String,
        supplier: String = "Smart Scan",
        notes: String = "",
    ): Result<Int> = guarded(OperationType.WRITE, "clinics/$clinicId/inventory_items/$itemId") {
        require(quantity in 1..10_000_000) { "Quantity must be between 1 and 10,000,000." }
        val uid = requireUserId()
        val members = clinicMembers(clinicId)
        val itemDoc = itemsRef(clinicId).document(itemId)
        // Read the batch revision before querying batches. The transaction below verifies
        // that this snapshot is still current before using the queried batch list.
        val initialItemSnapshot = itemDoc.get().await()
        if (!initialItemSnapshot.exists()) throw InventoryException("This item no longer exists.")
        val observedBatchRevision = initialItemSnapshot.getLong("batchRevision") ?: 0L
        val existingBatches = batchesRef(clinicId)
            .whereArrayContains("memberUids", uid)
            .get()
            .await()
            .toObjects(InventoryBatch::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            .filter { it.itemId == itemId }

        val cleanBatchNo = batchNumber.trim().take(80)
        val cleanMfg = mfgDate.trim().take(20)
        val cleanExp = expiryDate.trim().take(20)
        val cleanBb = bestBeforeDate.trim().take(20)
        val cleanReceived = dateReceived.trim().ifBlank { LocalDate.now().toString() }.take(20)
        val effectiveNewExpiry = cleanExp.ifBlank { cleanBb }

        val matchingExisting = existingBatches.firstOrNull { b ->
            val sameBatch = if (cleanBatchNo.isNotEmpty()) {
                b.batchNumber.equals(cleanBatchNo, ignoreCase = true)
            } else {
                b.batchNumber.isBlank()
            }
            sameBatch && b.effectiveExpiryDate == effectiveNewExpiry
        }

        val newBatchDocRef = batchesRef(clinicId).document()
        val legacyCarryoverRef = batchesRef(clinicId).document()
        val logRef = txRef(clinicId).document()
        val auditLogRef = auditRef(clinicId).document(logRef.id)

        db.runTransaction { t ->
            val snap = t.get(itemDoc)
            if (!snap.exists()) throw InventoryException("This item no longer exists.")
            val currentBatchRevision = snap.getLong("batchRevision") ?: 0L
            if (currentBatchRevision != observedBatchRevision) {
                throw InventoryException("Stock changed while this batch was being prepared. Refresh the item and try again.")
            }
            if (snap.getBoolean("discontinued") == true) {
                throw InventoryException("This item is discontinued. Reactivate it in Edit item before receiving a batch.")
            }

            val existingBatchSnaps = existingBatches.associate { b ->
                b.id to t.get(batchesRef(clinicId).document(b.id))
            }

            val currentStock = (snap.getLong("currentStock") ?: 0L).toInt()
            if (currentStock > 10_000_000 - quantity) {
                throw InventoryException("This receipt would exceed the maximum tracked stock quantity.")
            }
            val itemCode = (snap.getString("itemCode") ?: "ITEM").take(128)
            val batchMovements = mutableListOf<Map<String, Any>>()
            val existingBarcode = (snap.getString("barcode") ?: "").trim()

            // Convert legacy single-batch stock into a tracked InventoryBatch before adding a second batch
            val workingBatches = mutableListOf<InventoryBatch>()
            if (existingBatches.isEmpty() && currentStock > 0) {
                val legacyBatch = InventoryBatch(
                    id = legacyCarryoverRef.id,
                    itemId = itemId,
                    itemCode = itemCode,
                    batchNumber = (snap.getString("batchNumber") ?: "").trim(),
                    mfgDate = (snap.getString("mfgDate") ?: "").trim(),
                    expiryDate = (snap.getString("expiryDate") ?: "").trim(),
                    bestBeforeDate = "",
                    quantity = currentStock,
                    dateReceived = cleanReceived,
                )
                t.set(legacyCarryoverRef, legacyBatch.toCreateMap(clinicId, members, logRef.id))
                workingBatches += legacyBatch
                batchMovements += mapOf("batchId" to legacyBatch.id, "batchNumber" to legacyBatch.batchNumber, "quantityBefore" to 0, "quantityAfter" to currentStock, "quantityChanged" to currentStock, "changeType" to "LEGACY_CARRYOVER")
            } else {
                existingBatches.forEach { b ->
                    val bSnap = existingBatchSnaps[b.id]
                    if (bSnap != null && bSnap.exists()) {
                        val q = (bSnap.getLong("quantity") ?: b.quantity.toLong()).toInt()
                        workingBatches += b.copy(quantity = q)
                    }
                }
            }
            if (workingBatches.sumOf { it.quantity.toLong() } != currentStock.toLong()) {
                throw InventoryException("Tracked batch quantities do not match the item balance. Reconcile this item before receiving another batch.")
            }

            if (matchingExisting != null && existingBatchSnaps[matchingExisting.id]?.exists() == true) {
                val previousQty = workingBatches.first { it.id == matchingExisting.id }.quantity
                val updatedQty = (previousQty + quantity).coerceIn(0, 10_000_000)
                batchMovements += mapOf("batchId" to matchingExisting.id, "batchNumber" to cleanBatchNo, "batchNumberBefore" to matchingExisting.batchNumber, "batchNumberAfter" to cleanBatchNo, "mfgDateBefore" to matchingExisting.mfgDate, "mfgDateAfter" to cleanMfg.ifBlank { matchingExisting.mfgDate }, "expiryDateBefore" to matchingExisting.effectiveExpiryDate, "expiryDateAfter" to effectiveNewExpiry.ifBlank { matchingExisting.effectiveExpiryDate }, "quantityBefore" to previousQty, "quantityAfter" to updatedQty, "quantityChanged" to quantity, "changeType" to "IN")
                val targetRef = batchesRef(clinicId).document(matchingExisting.id)
                t.update(
                    targetRef,
                    mapOf(
                        "itemCode" to itemCode,
                        "batchNumber" to cleanBatchNo,
                        "mfgDate" to cleanMfg.ifBlank { matchingExisting.mfgDate },
                        "expiryDate" to cleanExp.ifBlank { matchingExisting.expiryDate },
                        "bestBeforeDate" to cleanBb.ifBlank { matchingExisting.bestBeforeDate },
                        "quantity" to updatedQty,
                        "lastOperationId" to logRef.id,
                        "dateReceived" to cleanReceived,
                        "memberUids" to members,
                        "lastUpdated" to FieldValue.serverTimestamp(),
                    ),
                )
                val idx = workingBatches.indexOfFirst { it.id == matchingExisting.id }
                if (idx >= 0) {
                    workingBatches[idx] = workingBatches[idx].copy(
                        quantity = updatedQty,
                        mfgDate = cleanMfg.ifBlank { matchingExisting.mfgDate },
                        expiryDate = cleanExp.ifBlank { matchingExisting.expiryDate },
                        bestBeforeDate = cleanBb.ifBlank { matchingExisting.bestBeforeDate },
                    )
                }
            } else {
                val created = InventoryBatch(
                    id = newBatchDocRef.id,
                    itemId = itemId,
                    itemCode = itemCode,
                    batchNumber = cleanBatchNo,
                    mfgDate = cleanMfg,
                    expiryDate = cleanExp,
                    bestBeforeDate = cleanBb,
                    quantity = quantity.coerceIn(0, 10_000_000),
                    dateReceived = cleanReceived,
                )
                t.set(newBatchDocRef, created.toCreateMap(clinicId, members, logRef.id))
                workingBatches += created
                batchMovements += mapOf("batchId" to created.id, "batchNumber" to cleanBatchNo, "quantityBefore" to 0, "quantityAfter" to created.quantity, "quantityChanged" to created.quantity, "changeType" to "BATCH_CREATED_IN")
            }

            val totalStock = workingBatches.sumOf { it.quantity.toLong() }.coerceIn(0L, 10_000_000L).toInt()
            val fefoPrimary = pickFefoSummaryBatch(workingBatches)

            val itemUpdates = mutableMapOf<String, Any>(
                "currentStock" to totalStock,
                "batchRevision" to (currentBatchRevision + 1L),
                "lastStockOperationId" to logRef.id,
                "memberUids" to members,
                "lastUpdated" to FieldValue.serverTimestamp(),
            )
            if (fefoPrimary != null) {
                itemUpdates["batchNumber"] = fefoPrimary.batchNumber.take(80)
                itemUpdates["mfgDate"] = fefoPrimary.mfgDate.take(20)
                itemUpdates["expiryDate"] = fefoPrimary.effectiveExpiryDate.take(20)
            }
            if (existingBarcode.isBlank() && optionalBarcodeToLink.isNotBlank()) {
                itemUpdates["barcode"] = optionalBarcodeToLink.trim().take(128)
            }
            t.update(itemDoc, itemUpdates)

            val batchAudit = buildList {
                if (cleanBatchNo.isNotEmpty()) add("Batch $cleanBatchNo")
                if (effectiveNewExpiry.isNotEmpty()) add("Exp $effectiveNewExpiry")
                if (notes.isNotBlank()) add(notes.trim())
            }.joinToString(" · ").take(500)

            t.set(
                logRef,
                mapOf(
                    "itemId" to itemId,
                    "itemCode" to itemCode,
                    "itemName" to (snap.getString("name") ?: "").take(200),
                    "type" to TxType.IN,
                    "auditOperationId" to logRef.id,
                    "quantity" to quantity,
                    "staffName" to staffName.trim().ifEmpty { "Staff" }.take(100),
                    "staffUserId" to staffUserId.trim().take(128),
                    "staffRole" to staffRole.trim(),
                    "wardOrSupplier" to supplier.trim().take(120),
                    "clinicId" to clinicId,
                    "memberUids" to members,
                    "timestamp" to FieldValue.serverTimestamp(),
                    "notes" to batchAudit,
                ),
            )
            t.set(
                auditLogRef,
                mapOf(
                    "operationId" to logRef.id,
                    "operation" to "STOCK_IN",
                    "itemId" to itemId,
                    "itemCode" to itemCode,
                    "itemName" to (snap.getString("name") ?: "").take(200),
                    "batchIds" to batchMovements.mapNotNull { it["batchId"] as? String }.distinct(),
                    "batchMovements" to batchMovements,
                    "itemStockBefore" to currentStock,
                    "itemStockAfter" to totalStock,
                    "quantityChanged" to (totalStock - currentStock),
                    "oldValues" to emptyMap<String, Any>(),
                    "newValues" to mapOf("barcodeLinked" to (existingBarcode.isBlank() && optionalBarcodeToLink.isNotBlank())),
                    "actorFirebaseUid" to uid,
                    "staffName" to staffName.trim().ifEmpty { "Staff" }.take(100),
                    "staffUserId" to staffUserId.trim().take(128),
                    "staffRole" to staffRole.trim().take(20),
                    "reason" to batchAudit,
                    "clinicId" to clinicId,
                    "memberUids" to members,
                    "timestamp" to FieldValue.serverTimestamp(),
                ),
            )
            totalStock
        }.await()
    }

    suspend fun recordTransaction(
        clinicId: String,
        itemId: String,
        type: String,
        quantity: Int,
        staffName: String,
        staffUserId: String,
        staffRole: String,
        wardOrSupplier: String,
        notes: String,
        newBatch: String,
        newExpiryDate: String = "",
        preferredBatchId: String? = null,
        newMfgDate: String = "",
        newBestBeforeDate: String = "",
    ): Result<Int> = guarded(OperationType.WRITE, "clinics/$clinicId/inventory_items/$itemId") {
        require(type == TxType.IN || type == TxType.OUT || type == TxType.DISPOSED) {
            "Unsupported stock movement type."
        }
        require(quantity in 1..10_000_000) { "Quantity must be between 1 and 10,000,000." }
        val normalizedExpiry = if (type == TxType.IN && newExpiryDate.isNotBlank()) {
            val parsed = CsvHelper.parseExpiryDate(newExpiryDate)
            if (!parsed.valid) {
                throw InventoryException("Expiry date '$newExpiryDate' could not be recognized. Use YYYY-MM-DD.")
            }
            parsed.isoDate.take(20)
        } else {
            ""
        }
        val uid = requireUserId()
        val members = clinicMembers(clinicId)
        val itemDoc = itemsRef(clinicId).document(itemId)
        // Capture the revision associated with the batch query. If any stock movement
        // commits before or during this operation, the transaction must not use stale batches.
        val initialItemSnapshot = itemDoc.get().await()
        if (!initialItemSnapshot.exists()) throw InventoryException("This item no longer exists.")
        val observedBatchRevision = initialItemSnapshot.getLong("batchRevision") ?: 0L
        val trackedBatches = batchesRef(clinicId)
            .whereArrayContains("memberUids", uid)
            .get()
            .await()
            .toObjects(InventoryBatch::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            .filter { it.itemId == itemId }
            .sortedWith(
                compareBy<InventoryBatch>(
                    { it.effectiveExpiryDate.ifBlank { "9999-12-31" } },
                    { it.dateReceived.ifBlank { "9999-12-31" } },
                    { it.batchNumber.lowercase() },
                )
            )

        val newBatchDocRef = batchesRef(clinicId).document()
        val legacyCarryoverRef = batchesRef(clinicId).document()
        val logRef = txRef(clinicId).document()
        val auditLogRef = auditRef(clinicId).document(logRef.id)
        val todayStr = LocalDate.now().toString()

        db.runTransaction { t ->
            val snap = t.get(itemDoc)
            if (!snap.exists()) throw InventoryException("This item no longer exists.")
            val currentBatchRevision = snap.getLong("batchRevision") ?: 0L
            if (currentBatchRevision != observedBatchRevision) {
                throw InventoryException("Stock changed while this transaction was being prepared. Refresh the item and try again.")
            }
            val isDiscontinued = snap.getBoolean("discontinued") == true
            if (isDiscontinued && type == TxType.IN) {
                throw InventoryException("This item is discontinued. Reactivate it in Edit item before adding new stock.")
            }

            // Read all batch docs upfront before any writes (Firestore transaction rule)
            val batchSnaps = trackedBatches.associate { b ->
                b.id to t.get(batchesRef(clinicId).document(b.id))
            }

            val current = (snap.getLong("currentStock") ?: 0L).toInt()
            if (type == TxType.IN && current > 10_000_000 - quantity) {
                throw InventoryException("This receipt would exceed the maximum tracked stock quantity.")
            }
            val itemCode = (snap.getString("itemCode") ?: "ITEM").take(128)
            val subtractsStock = type == TxType.OUT || type == TxType.DISPOSED
            if (subtractsStock && current < quantity) {
                throw InventoryException("Insufficient stock. Only $current on hand.")
            }

            val batchMovements = mutableListOf<Map<String, Any>>()
            val liveBatches = trackedBatches.mapNotNull { b ->
                val bSnap = batchSnaps[b.id]
                if (bSnap != null && bSnap.exists()) {
                    b.copy(quantity = (bSnap.getLong("quantity") ?: 0L).toInt())
                } else null
            }.toMutableList()
            if (liveBatches.isNotEmpty() && liveBatches.sumOf { it.quantity.toLong() } != current.toLong()) {
                throw InventoryException("Tracked batch quantities do not match the item balance. Reconcile this item before changing stock.")
            }

            val snapBatch = (snap.getString("batchNumber") ?: "").trim()
            val snapExpiry = (snap.getString("expiryDate") ?: "").trim()
            val snapMfg = (snap.getString("mfgDate") ?: "").trim()

            var updatedStock = if (subtractsStock) current - quantity else current + quantity
            val changes = mutableMapOf<String, Any>(
                "currentStock" to updatedStock,
                "batchRevision" to (currentBatchRevision + 1L),
                "lastStockOperationId" to logRef.id,
                "lastUpdated" to FieldValue.serverTimestamp(),
            )
            var auditBatchNote = ""

            if (liveBatches.isNotEmpty() || (type == TxType.IN && (newBatch.isNotBlank() || normalizedExpiry.isNotBlank() || newMfgDate.isNotBlank() || newBestBeforeDate.isNotBlank()))) {
                if (liveBatches.isEmpty() && current > 0) {
                    val legacy = InventoryBatch(
                        id = legacyCarryoverRef.id,
                        itemId = itemId,
                        itemCode = itemCode,
                        batchNumber = snapBatch,
                        mfgDate = snapMfg,
                        expiryDate = snapExpiry,
                        quantity = current,
                        dateReceived = todayStr,
                    )
                    t.set(legacyCarryoverRef, legacy.toCreateMap(clinicId, members, logRef.id))
                    liveBatches += legacy
                    batchMovements += mapOf(
                        "batchId" to legacy.id, "batchNumber" to legacy.batchNumber,
                        "quantityBefore" to 0, "quantityAfter" to current,
                        "quantityChanged" to current, "changeType" to "LEGACY_CARRYOVER",
                    )
                }

                if (subtractsStock) {
                    var remainingToDeduct = quantity
                    val orderedBatches = if (!preferredBatchId.isNullOrBlank()) {
                        val preferred = liveBatches.filter { it.id == preferredBatchId && it.quantity > 0 }
                        val rest = liveBatches.filter { it.id != preferredBatchId && it.quantity > 0 }
                        preferred + rest
                    } else {
                        liveBatches.filter { it.quantity > 0 }
                    }

                    val deductedLabels = mutableListOf<String>()
                    for (batch in orderedBatches) {
                        if (remainingToDeduct <= 0) break
                        val take = minOf(remainingToDeduct, batch.quantity)
                        val newBatchQty = batch.quantity - take
                        batchMovements += mapOf("batchId" to batch.id, "batchNumber" to batch.batchNumber, "quantityBefore" to batch.quantity, "quantityAfter" to newBatchQty, "quantityChanged" to -take, "changeType" to type)
                        t.update(
                            batchesRef(clinicId).document(batch.id),
                            mapOf(
                                "quantity" to newBatchQty,
                                "lastOperationId" to logRef.id,
                                "memberUids" to members,
                                "lastUpdated" to FieldValue.serverTimestamp(),
                            ),
                        )
                        val idx = liveBatches.indexOfFirst { it.id == batch.id }
                        if (idx >= 0) liveBatches[idx] = liveBatches[idx].copy(quantity = newBatchQty)
                        deductedLabels += listOfNotNull(
                            batch.batchNumber.takeIf { it.isNotBlank() }?.let { "Batch $it" },
                            batch.effectiveExpiryDate.takeIf { it.isNotBlank() }?.let { "Exp $it" },
                        ).joinToString(" · ")
                        remainingToDeduct -= take
                    }
                    if (remainingToDeduct > 0) {
                        throw InventoryException("Tracked batch quantities are insufficient for this movement. Reconcile the batches and try again.")
                    }
                    auditBatchNote = deductedLabels.filter { it.isNotBlank() }.joinToString(", ")
                } else {
                    val cleanBatch = newBatch.trim().take(80)
                    val cleanMfg = newMfgDate.trim().take(20)
                    val cleanBb = newBestBeforeDate.trim().take(20)
                    val effExp = normalizedExpiry.ifBlank { cleanBb }
                    val matchingBatch = liveBatches.firstOrNull { b ->
                        val sameBatch = if (cleanBatch.isNotEmpty()) {
                            b.batchNumber.equals(cleanBatch, ignoreCase = true)
                        } else b.batchNumber.isBlank()
                        sameBatch && b.effectiveExpiryDate == effExp
                    }
                    if (matchingBatch != null) {
                        val newBatchQty = matchingBatch.quantity + quantity
                        val updatedMfg = cleanMfg.ifBlank { matchingBatch.mfgDate }
                        val updatedExp = normalizedExpiry.ifBlank { matchingBatch.expiryDate }
                        val updatedBb = cleanBb.ifBlank { matchingBatch.bestBeforeDate }
                        batchMovements += mapOf(
                            "batchId" to matchingBatch.id,
                            "batchNumber" to matchingBatch.batchNumber,
                            "batchNumberBefore" to matchingBatch.batchNumber,
                            "batchNumberAfter" to matchingBatch.batchNumber,
                            "mfgDateBefore" to matchingBatch.mfgDate,
                            "mfgDateAfter" to updatedMfg,
                            "expiryDateBefore" to matchingBatch.effectiveExpiryDate,
                            "expiryDateAfter" to updatedExp.ifBlank { updatedBb }.ifBlank { matchingBatch.effectiveExpiryDate },
                            "quantityBefore" to matchingBatch.quantity,
                            "quantityAfter" to newBatchQty,
                            "quantityChanged" to quantity,
                            "changeType" to "IN",
                        )
                        t.update(
                            batchesRef(clinicId).document(matchingBatch.id),
                            mapOf(
                                "mfgDate" to updatedMfg,
                                "expiryDate" to updatedExp,
                                "bestBeforeDate" to updatedBb,
                                "quantity" to newBatchQty,
                                "lastOperationId" to logRef.id,
                                "dateReceived" to todayStr,
                                "memberUids" to members,
                                "lastUpdated" to FieldValue.serverTimestamp(),
                            ),
                        )
                        val idx = liveBatches.indexOfFirst { it.id == matchingBatch.id }
                        if (idx >= 0) {
                            liveBatches[idx] = liveBatches[idx].copy(
                                quantity = newBatchQty,
                                mfgDate = updatedMfg,
                                expiryDate = updatedExp,
                                bestBeforeDate = updatedBb,
                            )
                        }
                    } else {
                        val created = InventoryBatch(
                            id = newBatchDocRef.id,
                            itemId = itemId,
                            itemCode = itemCode,
                            batchNumber = cleanBatch,
                            mfgDate = cleanMfg,
                            expiryDate = normalizedExpiry,
                            bestBeforeDate = cleanBb,
                            quantity = quantity,
                            dateReceived = todayStr,
                        )
                        t.set(newBatchDocRef, created.toCreateMap(clinicId, members, logRef.id))
                        liveBatches += created
                        batchMovements += mapOf("batchId" to created.id, "batchNumber" to created.batchNumber, "quantityBefore" to 0, "quantityAfter" to created.quantity, "quantityChanged" to created.quantity, "changeType" to "BATCH_CREATED_IN")
                    }
                }

                updatedStock = liveBatches.sumOf { it.quantity.toLong() }.coerceIn(0L, 10_000_000L).toInt()
                changes["currentStock"] = updatedStock
                val fefo = pickFefoSummaryBatch(liveBatches)
                if (fefo != null) {
                    changes["batchNumber"] = fefo.batchNumber.take(80)
                    changes["mfgDate"] = fefo.mfgDate.take(20)
                    changes["expiryDate"] = fefo.effectiveExpiryDate.take(20)
                }
            } else {
                // Legacy single-item fallback (no batch rows)
                if (type == TxType.IN && newBatch.isNotBlank()) {
                    changes["batchNumber"] = newBatch.trim().take(80)
                }
                if (type == TxType.IN && normalizedExpiry.isNotBlank()) {
                    changes["expiryDate"] = normalizedExpiry
                }
            }

            t.update(itemDoc, changes)

            val auditPrefix = auditBatchNote.ifBlank {
                buildList {
                    if (snapBatch.isNotEmpty()) add("Batch $snapBatch")
                    if (snapExpiry.isNotEmpty()) add("Exp $snapExpiry")
                }.joinToString(" · ")
            }
            val trimmedNotes = notes.trim()
            val finalNotes = if (type == TxType.DISPOSED && auditPrefix.isNotEmpty()) {
                if (trimmedNotes.isEmpty()) auditPrefix else "$auditPrefix · $trimmedNotes"
            } else {
                trimmedNotes
            }.take(500)
            val auditReason = if (type == TxType.DISPOSED) {
                listOf(wardOrSupplier.trim(), finalNotes).filter { it.isNotBlank() }.joinToString(" · ").take(500)
            } else finalNotes

            t.set(
                logRef,
                mapOf(
                    "itemId" to itemId,
                    "itemCode" to itemCode,
                    "itemName" to (snap.getString("name") ?: "").take(200),
                    "type" to type,
                    "auditOperationId" to logRef.id,
                    "quantity" to quantity,
                    "staffName" to staffName.trim().ifEmpty { "Staff" }.take(100),
                    "staffUserId" to staffUserId.trim().take(128),
                    "staffRole" to staffRole.trim(),
                    "wardOrSupplier" to wardOrSupplier.trim().take(120),
                    "clinicId" to clinicId,
                    "memberUids" to members,
                    "timestamp" to FieldValue.serverTimestamp(),
                    "notes" to finalNotes,
                )
            )
            t.set(
                auditLogRef,
                mapOf(
                    "operationId" to logRef.id,
                    "operation" to when (type) {
                        TxType.IN -> "STOCK_IN"
                        TxType.OUT -> "STOCK_OUT"
                        else -> "DISPOSAL"
                    },
                    "itemId" to itemId,
                    "itemCode" to itemCode,
                    "itemName" to (snap.getString("name") ?: "").take(200),
                    "batchIds" to batchMovements.mapNotNull { it["batchId"] as? String }.distinct(),
                    "batchMovements" to batchMovements,
                    "itemStockBefore" to current,
                    "itemStockAfter" to updatedStock,
                    "quantityChanged" to (updatedStock - current),
                    "oldValues" to emptyMap<String, Any>(),
                    "newValues" to emptyMap<String, Any>(),
                    "actorFirebaseUid" to uid,
                    "staffName" to staffName.trim().ifEmpty { "Staff" }.take(100),
                    "staffUserId" to staffUserId.trim().take(128),
                    "staffRole" to staffRole.trim().take(20),
                    "reason" to auditReason,
                    "clinicId" to clinicId,
                    "memberUids" to members,
                    "timestamp" to FieldValue.serverTimestamp(),
                ),
            )
            updatedStock
        }.await()
    }

    private fun pickFefoSummaryBatch(batches: List<InventoryBatch>): InventoryBatch? {
        val active = batches.filter { it.quantity > 0 }
        val pool = active.ifEmpty { batches }
        return pool.minWithOrNull(
            compareBy<InventoryBatch>(
                { it.effectiveExpiryDate.ifBlank { "9999-12-31" } },
                { it.dateReceived.ifBlank { "9999-12-31" } },
                { it.batchNumber.lowercase() },
            )
        )
    }

    // ---- Helpers -------------------------------------------------------------

    private fun unwrapFirestoreError(e: Throwable): FirebaseFirestoreException? =
        generateSequence(e) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()

    private suspend fun <T> guarded(
        operationType: OperationType,
        path: String,
        block: suspend () -> T,
    ): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, operationType, path)
        Result.failure(friendly(e, path))
    }

    private fun friendly(e: Throwable, path: String = ""): Throwable {
        generateSequence(e) { it.cause }.filterIsInstance<InventoryException>().firstOrNull()?.let { return it }
        generateSequence(e) { it.cause }.filterIsInstance<IllegalArgumentException>().firstOrNull()?.let {
            return InventoryException(it.message ?: "Invalid input.")
        }
        val fs = unwrapFirestoreError(e)
        if (fs?.code == FirebaseFirestoreException.Code.UNAVAILABLE) {
            return InventoryException("No connection. Stock changes need a live connection so counts stay accurate.")
        }
        if (fs?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
            return when {
                path.contains("store_users") || path.contains("clinic_invites") ->
                    InventoryException("Permission denied. Only this clinic's Admin can manage users and PINs.")
                path.contains("inventory_batches") ->
                    InventoryException("Permission denied while saving batch records. Check your clinic access and try again.")
                path.contains("inventory_items") ->
                    InventoryException("Permission denied while saving inventory items. Make sure you are signed into this clinic and try again.")
                else ->
                    InventoryException("Permission denied for this clinic action.")
            }
        }
        return InventoryException(e.message ?: "Something went wrong. Try again.")
    }

    private fun InventoryItem.toMap(clinicId: String, memberUids: List<String>): Map<String, Any> = mapOf(
        "itemCode" to itemCode.trim().ifBlank { "ITEM" }.take(128),
        "barcode" to barcode.trim().take(128),
        "name" to name.trim().ifBlank { "Unnamed item" }.take(200),
        "brand" to brand.trim().take(120),
        "description" to description.trim().take(500),
        "packageSize" to packageSize.trim().take(80),
        "category" to category.trim().ifBlank { "Consumables" }.take(80),
        "unitOfMeasure" to unitOfMeasure.trim().ifBlank { "Pieces" }.take(40),
        "currentStock" to currentStock.coerceIn(0, 10_000_000),
        "batchRevision" to 0L,
        "lastStockOperationId" to lastStockOperationId,
        "reorderLevel" to reorderLevel.coerceIn(0, 10_000_000),
        "batchNumber" to batchNumber.trim().take(80),
        "mfgDate" to mfgDate.trim().take(20),
        "expiryDate" to expiryDate.trim().take(20),
        "discontinued" to discontinued,
        "clinicId" to clinicId,
        "memberUids" to memberUids.distinct().take(50),
        "lastUpdated" to FieldValue.serverTimestamp(),
    )

    private fun InventoryBatch.toCreateMap(clinicId: String, memberUids: List<String>, operationId: String = ""): Map<String, Any> = mapOf(
        "itemId" to itemId.trim().take(128),
        "itemCode" to itemCode.trim().ifBlank { "ITEM" }.take(128),
        "batchNumber" to batchNumber.trim().take(80),
        "mfgDate" to mfgDate.trim().take(20),
        "expiryDate" to expiryDate.trim().take(20),
        "bestBeforeDate" to bestBeforeDate.trim().take(20),
        "quantity" to quantity.coerceIn(0, 10_000_000),
        "dateReceived" to dateReceived.trim().take(20),
        "clinicId" to clinicId,
        "memberUids" to memberUids.distinct().take(50),
        "lastOperationId" to operationId,
        "createdAt" to FieldValue.serverTimestamp(),
        "lastUpdated" to FieldValue.serverTimestamp(),
    )
}
