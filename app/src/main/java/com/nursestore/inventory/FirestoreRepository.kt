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
import com.google.firebase.firestore.SetOptions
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
    private fun txRef(clinicId: String) = clinicDoc(clinicId).collection("stock_transactions")
    private fun usersRef(clinicId: String) = clinicDoc(clinicId).collection("store_users")
    private fun membersRef(clinicId: String) = clinicDoc(clinicId).collection("members")

    private fun requireUserId(): String =
        auth.currentUser?.uid ?: throw InventoryException("Please sign in with Google to continue.")

    private suspend fun clinicMembers(clinicId: String): List<String> {
        val uid = requireUserId()
        val snap = clinicDoc(clinicId).get().await()
        val members = (snap.get("memberUids") as? List<*>)
            ?.mapNotNull { it as? String }
            .orEmpty()
        return if (uid in members) members else (members + uid).distinct()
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
            val txDocs = txRef(clinicId).whereArrayContains("memberUids", uid).get().await().documents

            val staleRefs = buildList {
                (userDocs + itemDocs + txDocs).forEach { doc ->
                    val current = (doc.get("memberUids") as? List<*>)?.mapNotNull { it as? String }?.toSet().orEmpty()
                    if (current != targetSet) add(doc.reference)
                }
            }
            staleRefs.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { ref -> batch.update(ref, "memberUids", memberUids) }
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

            val userDocs = usersRef(clinicId).whereArrayContains("memberUids", uid).get().await().documents
            val itemDocs = itemsRef(clinicId).whereArrayContains("memberUids", uid).get().await().documents
            val txDocs = txRef(clinicId).whereArrayContains("memberUids", uid).get().await().documents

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
                addAll(txDocs.map { it.reference })
                addAll(inviteRefs)
                addAll(userDocs.map { it.reference })
                codeRef?.let(::add)
                addAll(otherMemberRefs)
            }

            preCleanupRefs.chunked(400).forEach { chunk ->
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

    suspend fun createItem(clinicId: String, item: InventoryItem): Result<Unit> =
        guarded(OperationType.CREATE, "clinics/$clinicId/inventory_items/${docIdFor(item.itemCode)}") {
            val members = clinicMembers(clinicId)
            val ref = itemsRef(clinicId).document(docIdFor(item.itemCode))
            db.runTransaction { t ->
                if (t.get(ref).exists()) {
                    throw InventoryException("An item with code ${item.itemCode} already exists in this clinic.")
                }
                t.set(ref, item.toMap(clinicId, members))
                Unit
            }.await()
        }

    suspend fun updateItem(clinicId: String, item: InventoryItem): Result<Unit> =
        guarded(OperationType.UPDATE, "clinics/$clinicId/inventory_items/${item.id}") {
            val members = clinicMembers(clinicId)
            itemsRef(clinicId).document(item.id).update(
                mapOf(
                    "name" to item.name,
                    "category" to item.category,
                    "unitOfMeasure" to item.unitOfMeasure,
                    "reorderLevel" to item.reorderLevel,
                    "batchNumber" to item.batchNumber,
                    "expiryDate" to item.expiryDate,
                    "memberUids" to members,
                    "lastUpdated" to FieldValue.serverTimestamp(),
                )
            ).await()
            Unit
        }

    suspend fun importItems(clinicId: String, list: List<InventoryItem>): Result<Int> =
        guarded(OperationType.WRITE, "clinics/$clinicId/inventory_items") {
            val members = clinicMembers(clinicId)
            list.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach {
                    batch.set(
                        itemsRef(clinicId).document(docIdFor(it.itemCode)),
                        it.toMap(clinicId, members),
                        SetOptions.merge(),
                    )
                }
                batch.commit().await()
            }
            list.size
        }

    suspend fun seedSamples(clinicId: String): Result<Int> {
        val today = LocalDate.now()
        val samples = listOf(
            InventoryItem(
                itemCode = "8901234500012", name = "20G IV Cannula", category = "Consumables",
                unitOfMeasure = "Pieces", currentStock = 240, reorderLevel = 100, batchNumber = "CN2406A",
                expiryDate = today.plusMonths(14).toString(),
            ),
            InventoryItem(
                itemCode = "8901234500029", name = "Nitrile Examination Gloves, M", category = "PPE",
                unitOfMeasure = "Boxes", currentStock = 18, reorderLevel = 20, batchNumber = "GL-8841",
                expiryDate = today.plusMonths(22).toString(),
            ),
            InventoryItem(
                itemCode = "8901234500036", name = "0.9% Sodium Chloride 500 ml", category = "IV Fluids",
                unitOfMeasure = "Bottles", currentStock = 64, reorderLevel = 40, batchNumber = "NS5002",
                expiryDate = today.plusMonths(9).toString(),
            ),
            InventoryItem(
                itemCode = "8901234500043", name = "Sterile Gauze Swab 10 x 10 cm", category = "Dressing",
                unitOfMeasure = "Packs", currentStock = 35, reorderLevel = 30, batchNumber = "GZ-1207",
                expiryDate = today.plusDays(20).toString(),
            ),
            InventoryItem(
                itemCode = "8901234500050", name = "Digital Thermometer", category = "Equipment",
                unitOfMeasure = "Pieces", currentStock = 6, reorderLevel = 2,
            ),
        )
        return importItems(clinicId, samples)
    }

    // ---- Writes: stock movement (atomic, Clinic-Scoped) ----------------------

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
    ): Result<Int> = guarded(OperationType.WRITE, "clinics/$clinicId/inventory_items/$itemId") {
        val members = clinicMembers(clinicId)
        val itemDoc = itemsRef(clinicId).document(itemId)
        db.runTransaction { t ->
            val snap = t.get(itemDoc)
            if (!snap.exists()) throw InventoryException("This item no longer exists.")
            val current = (snap.getLong("currentStock") ?: 0L).toInt()
            val updated = if (type == TxType.OUT) {
                if (current < quantity) throw InventoryException("Insufficient stock. Only $current on hand.")
                current - quantity
            } else {
                current + quantity
            }
            val changes = mutableMapOf<String, Any>(
                "currentStock" to updated,
                "lastUpdated" to FieldValue.serverTimestamp(),
            )
            if (type == TxType.IN && newBatch.isNotBlank()) changes["batchNumber"] = newBatch
            t.update(itemDoc, changes)

            val log = txRef(clinicId).document()
            t.set(
                log,
                mapOf(
                    "itemId" to itemId,
                    "itemCode" to (snap.getString("itemCode") ?: ""),
                    "itemName" to (snap.getString("name") ?: ""),
                    "type" to type,
                    "quantity" to quantity,
                    "staffName" to staffName,
                    "staffUserId" to staffUserId,
                    "staffRole" to staffRole,
                    "wardOrSupplier" to wardOrSupplier,
                    "clinicId" to clinicId,
                    "memberUids" to members,
                    "timestamp" to FieldValue.serverTimestamp(),
                    "notes" to notes,
                )
            )
            updated
        }.await()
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
        Result.failure(friendly(e))
    }

    private fun friendly(e: Throwable): Throwable {
        generateSequence(e) { it.cause }.filterIsInstance<InventoryException>().firstOrNull()?.let { return it }
        generateSequence(e) { it.cause }.filterIsInstance<IllegalArgumentException>().firstOrNull()?.let {
            return InventoryException(it.message ?: "Invalid input.")
        }
        val fs = unwrapFirestoreError(e)
        if (fs?.code == FirebaseFirestoreException.Code.UNAVAILABLE) {
            return InventoryException("No connection. Stock changes need a live connection so counts stay accurate.")
        }
        if (fs?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
            return InventoryException("Permission denied. Only this clinic's Admin can manage users and PINs.")
        }
        return InventoryException(e.message ?: "Something went wrong. Try again.")
    }

    private fun InventoryItem.toMap(clinicId: String, memberUids: List<String>): Map<String, Any> = mapOf(
        "itemCode" to itemCode.trim(),
        "name" to name,
        "category" to category,
        "unitOfMeasure" to unitOfMeasure,
        "currentStock" to currentStock,
        "reorderLevel" to reorderLevel,
        "batchNumber" to batchNumber,
        "expiryDate" to expiryDate,
        "clinicId" to clinicId,
        "memberUids" to memberUids,
        "lastUpdated" to FieldValue.serverTimestamp(),
    )
}
