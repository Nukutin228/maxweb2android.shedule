package com.example.data.firebase

import android.content.Context
import com.example.R
import com.example.data.model.AssessmentType
import com.example.data.model.DeadlinePriority
import com.example.data.model.GradeRecord
import com.example.data.model.LessonType
import com.example.data.model.ScheduleLesson
import com.example.data.model.ScheduleShareHostMeta
import com.example.data.model.ScheduleSourceType
import com.example.data.model.ShareClientStatus
import com.example.data.model.ShareClientType
import com.example.data.model.SharedClientRecord
import com.example.data.model.StudentDeadline
import com.example.data.model.StudentProfile
import com.example.data.model.ThemeMode
import com.example.data.model.WeekParity
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

class VuzFirestoreRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("Требуется вход через Google для работы с облаком.")
        if (expectedUserId != null && uid != expectedUserId) {
            throw IllegalStateException("Сессия пользователя изменилась.")
        }
        return uid
    }

    private fun userDoc(uid: String) = db.collection("users").document(uid)
    private fun lessonsCol(uid: String) = userDoc(uid).collection("lessons")
    private fun gradesCol(uid: String) = userDoc(uid).collection("grades")
    private fun deadlinesCol(uid: String) = userDoc(uid).collection("deadlines")
    private fun shareDirectoryDoc(key: String) = db.collection("shareDirectory").document(key)
    private fun shareHostDoc(hostUid: String) = db.collection("scheduleShares").document(hostUid)
    private fun shareClientsCol(hostUid: String) = shareHostDoc(hostUid).collection("clients")
    private fun shareSnapshotDoc(hostUid: String) = shareHostDoc(hostUid).collection("snapshots").document("current")
    private fun shareWebConfigDoc(hostUid: String) = shareHostDoc(hostUid).collection("private").document("webConfig")
    private fun shareWebAccessCol(hostUid: String) = shareHostDoc(hostUid).collection("webAccess")
    private fun shareWebSnapshotDoc(hostUid: String, feedSecret: String) =
        shareHostDoc(hostUid).collection("webSnapshots").document(feedSecret)

    // --- Real-time Observers ---

    fun observeProfile(userId: String): Flow<StudentProfile?> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid"
        emitAll(
            userDoc(uid).snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(
                            StudentProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    handleFlowError(error, OperationType.GET, path, uid)
                    throw error
                }
        )
    }

    fun observeLessons(userId: String): Flow<List<ScheduleLesson>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/lessons"
        emitAll(
            lessonsCol(uid).snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ScheduleLesson::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowError(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
    }

    fun observeGrades(userId: String): Flow<List<GradeRecord>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/grades"
        emitAll(
            gradesCol(uid).snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        GradeRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowError(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
    }

    fun observeDeadlines(userId: String): Flow<List<StudentDeadline>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/deadlines"
        emitAll(
            deadlinesCol(uid).snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        StudentDeadline::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    handleFlowError(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
    }

    private fun handleFlowError(
        error: Throwable,
        operationType: OperationType,
        path: String,
        uid: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
    }

    // --- Profile Mutations ---

    suspend fun ensureProfileInitialized(
        userId: String,
        displayName: String,
        email: String
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val docRef = userDoc(uid)
            val snapshot = docRef.get().await()
            if (!snapshot.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to displayName.trim().take(100),
                    "email" to email.trim().take(150),
                    "universityName" to "",
                    "groupName" to "",
                    "subgroup" to "",
                    "maxUsername" to "",
                    "scheduleSourceUrl" to "",
                    "scheduleSourceType" to ScheduleSourceType.MANUAL.name,
                    "portalUrl" to "",
                    "weekParityOffset" to 0L,
                    "reminderMinutesBefore" to 15L,
                    "notificationsEnabled" to true,
                    "muteWeekends" to false,
                    "themeMode" to ThemeMode.SYSTEM.name,
                    "onboardingCompleted" to false,
                    "shareKey" to "",
                    "linkedHostUserId" to "",
                    "linkedHostName" to "",
                    "linkedShareKey" to "",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateProfileFields(
        userId: String,
        universityName: String? = null,
        groupName: String? = null,
        subgroup: String? = null,
        maxUsername: String? = null,
        scheduleSourceUrl: String? = null,
        scheduleSourceType: ScheduleSourceType? = null,
        portalUrl: String? = null,
        weekParityOffset: Int? = null,
        reminderMinutesBefore: Int? = null,
        notificationsEnabled: Boolean? = null,
        muteWeekends: Boolean? = null,
        themeMode: ThemeMode? = null,
        onboardingCompleted: Boolean? = null,
        shareKey: String? = null,
        linkedHostUserId: String? = null,
        linkedHostName: String? = null,
        linkedShareKey: String? = null,
        markSyncedNow: Boolean = false
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId(userId)
            val updates = mutableMapOf<String, Any>(
                "updatedAt" to FieldValue.serverTimestamp()
            )
            universityName?.let { updates["universityName"] = it.trim().take(150) }
            groupName?.let { updates["groupName"] = it.trim().take(60) }
            subgroup?.let { updates["subgroup"] = it.trim().take(30) }
            maxUsername?.let { updates["maxUsername"] = it.trim().take(64) }
            scheduleSourceUrl?.let { updates["scheduleSourceUrl"] = it.trim().take(500) }
            scheduleSourceType?.let { updates["scheduleSourceType"] = it.name }
            portalUrl?.let { updates["portalUrl"] = it.trim().take(500) }
            weekParityOffset?.let { updates["weekParityOffset"] = it.coerceIn(0, 1).toLong() }
            reminderMinutesBefore?.let {
                val allowed = listOf(5, 10, 15, 30, 60)
                updates["reminderMinutesBefore"] = (if (it in allowed) it else 15).toLong()
            }
            notificationsEnabled?.let { updates["notificationsEnabled"] = it }
            muteWeekends?.let { updates["muteWeekends"] = it }
            themeMode?.let { updates["themeMode"] = it.name }
            onboardingCompleted?.let { updates["onboardingCompleted"] = it }
            shareKey?.let { updates["shareKey"] = it.trim().uppercase(Locale.US).take(16) }
            linkedHostUserId?.let { updates["linkedHostUserId"] = it.trim().take(128) }
            linkedHostName?.let { updates["linkedHostName"] = it.trim().take(120) }
            linkedShareKey?.let { updates["linkedShareKey"] = it.trim().uppercase(Locale.US).take(16) }
            if (markSyncedNow) {
                updates["lastSyncedAt"] = FieldValue.serverTimestamp()
            }

            userDoc(uid).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // --- Lessons Mutations ---

    suspend fun saveLesson(userId: String, lesson: ScheduleLesson): Result<Unit> {
        val isCreate = lesson.id.isBlank()
        var path = "users/$userId/lessons"
        return try {
            val uid = requireUserId(userId)
            val cleanTitle = lesson.title.trim().take(150)
            require(cleanTitle.isNotEmpty()) { "Название предмета не может быть пустым." }
            val cleanStart = lesson.startTime.trim()
            val cleanEnd = lesson.endTime.trim()
            val timeRegex = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")
            require(timeRegex.matches(cleanStart) && timeRegex.matches(cleanEnd)) {
                "Время должно быть в формате ЧЧ:ММ."
            }
            val cleanDate = lesson.specificDate.trim()
            if (cleanDate.isNotEmpty()) {
                require(Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$").matches(cleanDate)) {
                    "Дата должна быть в формате ГГГГ-ММ-ДД."
                }
            }

            val dayOfWeek = lesson.dayOfWeek.coerceIn(1L, 7L)
            val typeName = LessonType.fromRaw(lesson.lessonType).name
            val cleanCustomType = lesson.customLessonType.trim().take(40)
            val parityName = WeekParity.fromRaw(lesson.weekParity).name
            val sourceName = ScheduleSourceType.fromRaw(lesson.source).name

            if (isCreate) {
                val docRef = lessonsCol(uid).document()
                path = docRef.path
                val payload = mapOf(
                    "userId" to uid,
                    "title" to cleanTitle,
                    "lessonType" to typeName,
                    "customLessonType" to cleanCustomType,
                    "dayOfWeek" to dayOfWeek,
                    "specificDate" to cleanDate,
                    "weekParity" to parityName,
                    "startTime" to cleanStart,
                    "endTime" to cleanEnd,
                    "room" to lesson.room.trim().take(100),
                    "teacher" to lesson.teacher.trim().take(120),
                    "notes" to lesson.notes.trim().take(500),
                    "source" to sourceName,
                    "externalUid" to lesson.externalUid.trim().take(128),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            } else {
                val docRef = lessonsCol(uid).document(lesson.id)
                path = docRef.path
                val updates = mapOf(
                    "title" to cleanTitle,
                    "lessonType" to typeName,
                    "customLessonType" to cleanCustomType,
                    "dayOfWeek" to dayOfWeek,
                    "specificDate" to cleanDate,
                    "weekParity" to parityName,
                    "startTime" to cleanStart,
                    "endTime" to cleanEnd,
                    "room" to lesson.room.trim().take(100),
                    "teacher" to lesson.teacher.trim().take(120),
                    "notes" to lesson.notes.trim().take(500),
                    "source" to sourceName,
                    "externalUid" to lesson.externalUid.trim().take(128),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(
                e,
                if (isCreate) OperationType.CREATE else OperationType.UPDATE,
                path
            )
            Result.failure(e)
        }
    }

    suspend fun deleteLesson(userId: String, lessonId: String): Result<Unit> {
        val path = "users/$userId/lessons/$lessonId"
        return try {
            val uid = requireUserId(userId)
            require(lessonId.isNotBlank()) { "Некорректный ID занятия." }
            lessonsCol(uid).document(lessonId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    /**
     * Replaces previously synced lessons of the same source while preserving manually added classes.
     */
    suspend fun replaceSyncedLessons(
        userId: String,
        importedLessons: List<ScheduleLesson>,
        sourceType: ScheduleSourceType
    ): Result<Int> {
        val path = "users/$userId/lessons"
        return try {
            val uid = requireUserId(userId)
            val existingSnap = lessonsCol(uid).get().await()
            val toDelete = existingSnap.documents.filter { doc ->
                val src = doc.getString("source") ?: ""
                src == ScheduleSourceType.ICAL.name || src == ScheduleSourceType.JSON.name
            }

            val limitedImports = importedLessons.take(250)

            // 1. Delete previously synced lessons first in dedicated batch(es)
            var deleteBatch = db.batch()
            var deleteCount = 0
            for (doc in toDelete) {
                deleteBatch.delete(doc.reference)
                deleteCount++
                if (deleteCount >= 400) {
                    deleteBatch.commit().await()
                    deleteBatch = db.batch()
                    deleteCount = 0
                }
            }
            if (deleteCount > 0) {
                deleteBatch.commit().await()
            }

            // 2. Write newly synced lessons in dedicated batch(es)
            var writeBatch = db.batch()
            var writeCount = 0
            val timeRegex = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")
            var written = 0
            limitedImports.forEachIndexed { idx, lesson ->
                val title = lesson.title.trim().take(150)
                if (title.isEmpty()) return@forEachIndexed
                val start = if (timeRegex.matches(lesson.startTime)) lesson.startTime else "09:00"
                val end = if (timeRegex.matches(lesson.endTime)) lesson.endTime else "10:35"
                val specificDate = if (Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$").matches(lesson.specificDate)) {
                    lesson.specificDate
                } else {
                    ""
                }
                val docId = stableDocId(
                    "sync_${sourceType.name.lowercase()}_${idx}_${lesson.externalUid.ifBlank { "$title-$start-$specificDate" }}"
                )
                val docRef = lessonsCol(uid).document(docId)
                val payload = mapOf(
                    "userId" to uid,
                    "title" to title,
                    "lessonType" to LessonType.fromRaw(lesson.lessonType).name,
                    "customLessonType" to lesson.customLessonType.trim().take(40),
                    "dayOfWeek" to lesson.dayOfWeek.coerceIn(1L, 7L),
                    "specificDate" to specificDate,
                    "weekParity" to WeekParity.fromRaw(lesson.weekParity).name,
                    "startTime" to start,
                    "endTime" to end,
                    "room" to lesson.room.trim().take(100),
                    "teacher" to lesson.teacher.trim().take(120),
                    "notes" to lesson.notes.trim().take(500),
                    "source" to sourceType.name,
                    "externalUid" to lesson.externalUid.trim().take(128),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                writeBatch.set(docRef, payload)
                writeCount++
                written++
                if (writeCount >= 400) {
                    writeBatch.commit().await()
                    writeBatch = db.batch()
                    writeCount = 0
                }
            }
            if (writeCount > 0) {
                writeBatch.commit().await()
            }

            // Update lastSyncedAt on profile
            userDoc(uid).update(
                mapOf(
                    "lastSyncedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            Result.success(written)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    private fun stableDocId(seed: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())
        return "ls_" + digest.take(12).joinToString("") { "%02x".format(it) }
    }

    suspend fun clearAllLessons(userId: String): Result<Int> {
        val path = "users/$userId/lessons"
        return try {
            val uid = requireUserId(userId)
            val existingSnap = lessonsCol(uid).get().await()
            var deleted = 0
            var delBatch = db.batch()
            var inBatch = 0
            for (doc in existingSnap.documents) {
                delBatch.delete(doc.reference)
                inBatch++
                deleted++
                if (inBatch >= 400) {
                    delBatch.commit().await()
                    delBatch = db.batch()
                    inBatch = 0
                }
            }
            if (inBatch > 0) {
                delBatch.commit().await()
            }
            Result.success(deleted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun batchAppendLessons(
        userId: String,
        lessons: List<ScheduleLesson>,
        replaceMatchingDays: Boolean = false
    ): Result<Int> {
        val path = "users/$userId/lessons"
        return try {
            val uid = requireUserId(userId)
            val dateRegex = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
            val timeRegex = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")

            val sanitizedIncoming = lessons.take(200).mapNotNull { lesson ->
                val title = lesson.title.trim().take(150)
                if (title.isEmpty()) return@mapNotNull null
                val start = if (timeRegex.matches(lesson.startTime)) lesson.startTime else "08:00"
                val end = if (timeRegex.matches(lesson.endTime)) lesson.endTime else "09:30"
                val validSpecificDate = lesson.specificDate.trim().takeIf { dateRegex.matches(it) }.orEmpty()
                ScheduleLesson(
                    userId = uid,
                    title = title,
                    lessonType = LessonType.fromRaw(lesson.lessonType).name,
                    customLessonType = lesson.customLessonType.trim().take(40),
                    dayOfWeek = lesson.dayOfWeek.coerceIn(1L, 7L),
                    specificDate = validSpecificDate,
                    weekParity = WeekParity.fromRaw(lesson.weekParity).name,
                    startTime = start,
                    endTime = end,
                    room = lesson.room.trim().take(100),
                    teacher = lesson.teacher.trim().take(120),
                    notes = lesson.notes.trim().take(500),
                    source = ScheduleSourceType.fromRaw(lesson.source).name,
                    externalUid = lesson.externalUid.trim().take(128)
                )
            }

            val docsToDelete = mutableListOf<com.google.firebase.firestore.DocumentReference>()
            val existingFingerprints = mutableMapOf<String, MutableList<com.google.firebase.firestore.DocumentSnapshot>>()

            if (replaceMatchingDays && sanitizedIncoming.isNotEmpty()) {
                val targetDates = sanitizedIncoming.mapNotNull { it.specificDate.takeIf { d -> d.isNotBlank() } }.toSet()
                val targetDays = sanitizedIncoming.map { it.dayOfWeek }.toSet()
                val existingSnap = lessonsCol(uid).get().await()
                for (doc in existingSnap.documents) {
                    val dow = doc.getLong("dayOfWeek") ?: -1L
                    val specDate = doc.getString("specificDate").orEmpty().trim()
                    val matchesScope = (specDate.isNotBlank() && specDate in targetDates) ||
                        (specDate.isBlank() && dow in targetDays)
                    if (matchesScope) {
                        val fp = lessonSnapshotFingerprint(doc)
                        existingFingerprints.getOrPut(fp) { mutableListOf() }.add(doc)
                    }
                }
            }

            val toWrite = mutableListOf<ScheduleLesson>()
            for (incomingLesson in sanitizedIncoming) {
                val fp = lessonFingerprint(incomingLesson)
                val matchingDocs = existingFingerprints[fp]
                if (!matchingDocs.isNullOrEmpty()) {
                    // Identical lesson already stored on server -> keep untouched for fast diffing
                    matchingDocs.removeAt(0)
                } else {
                    toWrite.add(incomingLesson)
                }
            }

            // Any leftover docs in scope that weren't matched by incoming lessons should be deleted
            for (leftover in existingFingerprints.values) {
                for (doc in leftover) {
                    docsToDelete.add(doc.reference)
                }
            }

            // Execute deletes + writes + profile timestamp in a single combined WriteBatch when possible
            var batch = db.batch()
            var opsInBatch = 0

            suspend fun flushIfNeeded(force: Boolean = false) {
                if (opsInBatch >= 420 || (force && opsInBatch > 0)) {
                    batch.commit().await()
                    batch = db.batch()
                    opsInBatch = 0
                }
            }

            for (ref in docsToDelete) {
                batch.delete(ref)
                opsInBatch++
                flushIfNeeded()
            }

            for (lesson in toWrite) {
                val docRef = lessonsCol(uid).document()
                val payload = mapOf(
                    "userId" to uid,
                    "title" to lesson.title,
                    "lessonType" to lesson.lessonType,
                    "customLessonType" to lesson.customLessonType,
                    "dayOfWeek" to lesson.dayOfWeek,
                    "specificDate" to lesson.specificDate,
                    "weekParity" to lesson.weekParity,
                    "startTime" to lesson.startTime,
                    "endTime" to lesson.endTime,
                    "room" to lesson.room,
                    "teacher" to lesson.teacher,
                    "notes" to lesson.notes,
                    "source" to lesson.source,
                    "externalUid" to lesson.externalUid,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                batch.set(docRef, payload)
                opsInBatch++
                flushIfNeeded()
            }

            batch.update(
                userDoc(uid),
                mapOf(
                    "lastSyncedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            opsInBatch++
            flushIfNeeded(force = true)

            Result.success(sanitizedIncoming.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    private fun lessonFingerprint(l: ScheduleLesson): String = listOf(
        l.title,
        l.lessonType,
        l.customLessonType,
        l.dayOfWeek.toString(),
        l.specificDate,
        l.weekParity,
        l.startTime,
        l.endTime,
        l.room,
        l.teacher,
        l.notes,
        l.source
    ).joinToString("|")

    private fun lessonSnapshotFingerprint(doc: DocumentSnapshot): String = listOf(
        doc.getString("title").orEmpty(),
        doc.getString("lessonType").orEmpty(),
        doc.getString("customLessonType").orEmpty(),
        (doc.getLong("dayOfWeek") ?: 1L).toString(),
        doc.getString("specificDate").orEmpty(),
        doc.getString("weekParity").orEmpty(),
        doc.getString("startTime").orEmpty(),
        doc.getString("endTime").orEmpty(),
        doc.getString("room").orEmpty(),
        doc.getString("teacher").orEmpty(),
        doc.getString("notes").orEmpty(),
        doc.getString("source").orEmpty()
    ).joinToString("|")

    // --- Grades Mutations ---

    suspend fun saveGrade(userId: String, grade: GradeRecord): Result<Unit> {
        val isCreate = grade.id.isBlank()
        var path = "users/$userId/grades"
        return try {
            val uid = requireUserId(userId)
            val cleanSubject = grade.subject.trim().take(150)
            require(cleanSubject.isNotEmpty()) { "Укажите название предмета." }
            val cleanLabel = grade.gradeLabel.trim().take(30)
            require(cleanLabel.isNotEmpty()) { "Укажите оценку или статус." }

            val semester = grade.semester.coerceIn(1L, 12L)
            val typeName = AssessmentType.fromRaw(grade.assessmentType).name
            val score = grade.numericScore.coerceIn(0L, 100L)
            val credits = grade.credits.coerceIn(0L, 20L)

            if (isCreate) {
                val docRef = gradesCol(uid).document()
                path = docRef.path
                val payload = mapOf(
                    "userId" to uid,
                    "subject" to cleanSubject,
                    "semester" to semester,
                    "assessmentType" to typeName,
                    "gradeLabel" to cleanLabel,
                    "numericScore" to score,
                    "credits" to credits,
                    "teacher" to grade.teacher.trim().take(120),
                    "dateLabel" to grade.dateLabel.trim().take(30),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            } else {
                val docRef = gradesCol(uid).document(grade.id)
                path = docRef.path
                val updates = mapOf(
                    "subject" to cleanSubject,
                    "semester" to semester,
                    "assessmentType" to typeName,
                    "gradeLabel" to cleanLabel,
                    "numericScore" to score,
                    "credits" to credits,
                    "teacher" to grade.teacher.trim().take(120),
                    "dateLabel" to grade.dateLabel.trim().take(30),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(
                e,
                if (isCreate) OperationType.CREATE else OperationType.UPDATE,
                path
            )
            Result.failure(e)
        }
    }

    suspend fun deleteGrade(userId: String, gradeId: String): Result<Unit> {
        val path = "users/$userId/grades/$gradeId"
        return try {
            val uid = requireUserId(userId)
            require(gradeId.isNotBlank())
            gradesCol(uid).document(gradeId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- Deadlines Mutations ---

    suspend fun saveDeadline(userId: String, deadline: StudentDeadline): Result<Unit> {
        val isCreate = deadline.id.isBlank()
        var path = "users/$userId/deadlines"
        return try {
            val uid = requireUserId(userId)
            val cleanTitle = deadline.title.trim().take(150)
            require(cleanTitle.isNotEmpty()) { "Укажите название задачи." }
            val dueMillis = deadline.dueDateMillis.coerceAtLeast(0L)
            val priorityName = DeadlinePriority.fromRaw(deadline.priority).name

            if (isCreate) {
                val docRef = deadlinesCol(uid).document()
                path = docRef.path
                val payload = mapOf(
                    "userId" to uid,
                    "title" to cleanTitle,
                    "subject" to deadline.subject.trim().take(150),
                    "dueDateMillis" to dueMillis,
                    "priority" to priorityName,
                    "completed" to deadline.completed,
                    "notes" to deadline.notes.trim().take(500),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            } else {
                val docRef = deadlinesCol(uid).document(deadline.id)
                path = docRef.path
                val updates = mapOf(
                    "title" to cleanTitle,
                    "subject" to deadline.subject.trim().take(150),
                    "dueDateMillis" to dueMillis,
                    "priority" to priorityName,
                    "completed" to deadline.completed,
                    "notes" to deadline.notes.trim().take(500),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(
                e,
                if (isCreate) OperationType.CREATE else OperationType.UPDATE,
                path
            )
            Result.failure(e)
        }
    }

    suspend fun toggleDeadlineCompleted(
        userId: String,
        deadlineId: String,
        completed: Boolean
    ): Result<Unit> {
        val path = "users/$userId/deadlines/$deadlineId"
        return try {
            val uid = requireUserId(userId)
            require(deadlineId.isNotBlank())
            deadlinesCol(uid).document(deadlineId).update(
                mapOf(
                    "completed" to completed,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteDeadline(userId: String, deadlineId: String): Result<Unit> {
        val path = "users/$userId/deadlines/$deadlineId"
        return try {
            val uid = requireUserId(userId)
            require(deadlineId.isNotBlank())
            deadlinesCol(uid).document(deadlineId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // --- Key-Based Server Schedule Sharing ---

    data class SharedSnapshotPayload(
        val groupName: String,
        val universityName: String,
        val weekParityOffset: Long,
        val lessons: List<ScheduleLesson>
    )

    data class NamedIphoneExportHandle(
        val hostUserId: String,
        val shareKey: String,
        val clientId: String,
        val webToken: String,
        val recipientName: String
    )

    fun observeShareHostMeta(hostUserId: String): Flow<ScheduleShareHostMeta?> = flow {
        val uid = requireUserId(hostUserId)
        val path = "scheduleShares/$uid"
        emitAll(
            shareHostDoc(uid).snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(
                            ScheduleShareHostMeta::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    handleFlowError(error, OperationType.GET, path, uid)
                    throw error
                }
        )
    }

    fun observeShareClients(hostUserId: String): Flow<List<SharedClientRecord>> = flow {
        val uid = requireUserId(hostUserId)
        val path = "scheduleShares/$uid/clients"
        emitAll(
            shareClientsCol(uid).snapshots()
                .map { snap ->
                    snap.toObjects(
                        SharedClientRecord::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareBy<SharedClientRecord>(
                            { it.resolvedStatus() != ShareClientStatus.PENDING },
                            { it.clientDisplayName.lowercase(Locale("ru", "RU")) },
                            { it.clientEmail.lowercase(Locale.US) }
                        )
                    )
                }
                .catch { error ->
                    handleFlowError(error, OperationType.LIST, path, uid)
                    throw error
                }
        )
    }

    fun observeClientMembership(
        hostUserId: String,
        clientUserId: String
    ): Flow<SharedClientRecord?> = flow {
        val uid = requireUserId(clientUserId)
        val path = "scheduleShares/$hostUserId/clients/$uid"
        emitAll(
            shareClientsCol(hostUserId).document(uid).snapshots()
                .map { snap ->
                    if (snap.exists()) {
                        snap.toObject(
                            SharedClientRecord::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        emit(null)
                    } else {
                        handleFlowError(error, OperationType.GET, path, uid)
                        throw error
                    }
                }
        )
    }

    /**
     * Checks directly against the Firestore server whether the client's membership document was deleted.
     * Returns true ONLY when the server definitively confirms the document does not exist.
     * Returns false when offline or on transient network errors so clients are never detached offline.
     */
    suspend fun confirmClientMembershipMissingOnServer(
        hostUserId: String,
        clientUserId: String
    ): Boolean {
        val uid = auth.currentUser?.uid ?: return false
        if (uid != clientUserId || hostUserId.isBlank()) return false
        return try {
            val snap = shareClientsCol(hostUserId).document(uid).get(Source.SERVER).await()
            !snap.exists()
        } catch (_: Exception) {
            false
        }
    }

    fun observeSharedScheduleSnapshot(
        hostUserId: String,
        currentUserId: String
    ): Flow<SharedSnapshotPayload?> = flow {
        val uid = requireUserId(currentUserId)
        val path = "scheduleShares/$hostUserId/snapshots/current"
        emitAll(
            shareSnapshotDoc(hostUserId).snapshots()
                .map { snap ->
                    if (!snap.exists()) return@map null
                    val rawList = (snap.get("lessons") as? List<*>) ?: emptyList<Any?>()
                    val parsedLessons = rawList.mapIndexedNotNull { idx, item ->
                        val map = item as? Map<*, *> ?: return@mapIndexedNotNull null
                        val title = (map["title"] as? String)?.trim().orEmpty()
                        if (title.isEmpty()) return@mapIndexedNotNull null
                        ScheduleLesson(
                            id = "shared_${hostUserId}_$idx",
                            userId = hostUserId,
                            title = title,
                            lessonType = LessonType.fromRaw(map["lessonType"] as? String).name,
                            customLessonType = (map["customLessonType"] as? String).orEmpty().trim().take(40),
                            dayOfWeek = ((map["dayOfWeek"] as? Number)?.toLong() ?: 1L).coerceIn(1L, 7L),
                            specificDate = (map["specificDate"] as? String).orEmpty(),
                            weekParity = WeekParity.fromRaw(map["weekParity"] as? String).name,
                            startTime = (map["startTime"] as? String).orEmpty().ifBlank { "08:00" },
                            endTime = (map["endTime"] as? String).orEmpty().ifBlank { "09:30" },
                            room = (map["room"] as? String).orEmpty(),
                            teacher = (map["teacher"] as? String).orEmpty(),
                            notes = (map["notes"] as? String).orEmpty(),
                            source = ScheduleSourceType.fromRaw(map["source"] as? String).name,
                            externalUid = (map["externalUid"] as? String).orEmpty()
                        )
                    }
                    SharedSnapshotPayload(
                        groupName = snap.getString("groupName").orEmpty(),
                        universityName = snap.getString("universityName").orEmpty(),
                        weekParityOffset = (snap.getLong("weekParityOffset") ?: 0L).coerceIn(0L, 1L),
                        lessons = parsedLessons
                    )
                }
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        // Host revoked access or paused sharing -> seamlessly yield null
                        emit(null)
                    } else {
                        handleFlowError(error, OperationType.GET, path, uid)
                        throw error
                    }
                }
        )
    }

    suspend fun enableOrRotateScheduleShare(
        userId: String,
        profile: StudentProfile?,
        currentLessons: List<ScheduleLesson>,
        rotateKey: Boolean = false
    ): Result<String> {
        val path = "scheduleShares/$userId"
        return try {
            val uid = requireUserId(userId)
            val userSnap = userDoc(uid).get(Source.SERVER).await()
            if (!userSnap.exists()) {
                ensureProfileInitialized(
                    userId = uid,
                    displayName = profile?.displayName ?: auth.currentUser?.displayName.orEmpty(),
                    email = profile?.email ?: auth.currentUser?.email.orEmpty()
                ).getOrThrow()
            }

            val existingHostSnap = shareHostDoc(uid).get(Source.SERVER).await()
            val oldKey = profile?.shareKey?.trim().orEmpty()
                .ifBlank { existingHostSnap.getString("shareKey").orEmpty() }
                .let { normalizeShareKey(it) }

            val newKey = if (!rotateKey && isValidShareKeyFormat(oldKey)) {
                oldKey
            } else {
                generateUniqueShareKey()
            }

            val hostDisplayName = profile?.displayName?.trim().orEmpty()
                .ifBlank { auth.currentUser?.displayName?.trim().orEmpty() }
                .ifBlank { "Студент" }
                .take(100)
            val groupName = profile?.groupName?.trim().orEmpty().take(60)
            val universityName = profile?.universityName?.trim().orEmpty().take(150)
            val parityOffset = (profile?.weekParityOffset ?: 0L).coerceIn(0L, 1L)
            val snapshotExists = shareSnapshotDoc(uid).get(Source.SERVER).await().exists()
            val webConfigSnap = shareWebConfigDoc(uid).get(Source.SERVER).await()
            val existingFeedSecret = webConfigSnap.getString("webFeedSecret").orEmpty()
            val webFeedSecret = if (isValidWebTokenFormat(existingFeedSecret)) {
                existingFeedSecret
            } else {
                generateSecureWebToken()
            }
            val webSnapshotExists = if (isValidWebTokenFormat(existingFeedSecret)) {
                shareWebSnapshotDoc(uid, webFeedSecret).get(Source.SERVER).await().exists()
            } else {
                false
            }
            val serializedLessons = serializeLessonsForSnapshot(currentLessons)

            val batch = db.batch()
            if (isValidShareKeyFormat(oldKey) && oldKey != newKey) {
                val oldDirSnap = shareDirectoryDoc(oldKey).get(Source.SERVER).await()
                if (oldDirSnap.exists() && oldDirSnap.getString("hostUserId") == uid) {
                    batch.delete(shareDirectoryDoc(oldKey))
                }
            }

            val dirSnap = shareDirectoryDoc(newKey).get(Source.SERVER).await()
            val dirExistsForMe = dirSnap.exists() && dirSnap.getString("hostUserId") == uid
            if (dirExistsForMe) {
                batch.update(
                    shareDirectoryDoc(newKey),
                    mapOf(
                        "hostDisplayName" to hostDisplayName,
                        "groupName" to groupName,
                        "universityName" to universityName,
                        "active" to true,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.set(
                    shareDirectoryDoc(newKey),
                    mapOf(
                        "shareKey" to newKey,
                        "hostUserId" to uid,
                        "hostDisplayName" to hostDisplayName,
                        "groupName" to groupName,
                        "universityName" to universityName,
                        "active" to true,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            if (existingHostSnap.exists()) {
                batch.update(
                    shareHostDoc(uid),
                    mapOf(
                        "shareKey" to newKey,
                        "hostDisplayName" to hostDisplayName,
                        "universityName" to universityName,
                        "groupName" to groupName,
                        "weekParityOffset" to parityOffset,
                        "active" to true,
                        "lastSyncedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.set(
                    shareHostDoc(uid),
                    mapOf(
                        "hostUserId" to uid,
                        "shareKey" to newKey,
                        "hostDisplayName" to hostDisplayName,
                        "universityName" to universityName,
                        "groupName" to groupName,
                        "weekParityOffset" to parityOffset,
                        "active" to true,
                        "lastSyncedAt" to FieldValue.serverTimestamp(),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            if (snapshotExists) {
                batch.update(
                    shareSnapshotDoc(uid),
                    mapOf(
                        "groupName" to groupName,
                        "universityName" to universityName,
                        "weekParityOffset" to parityOffset,
                        "lessons" to serializedLessons,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.set(
                    shareSnapshotDoc(uid),
                    mapOf(
                        "hostUserId" to uid,
                        "groupName" to groupName,
                        "universityName" to universityName,
                        "weekParityOffset" to parityOffset,
                        "lessons" to serializedLessons,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            if (!webConfigSnap.exists()) {
                batch.set(
                    shareWebConfigDoc(uid),
                    mapOf(
                        "hostUserId" to uid,
                        "webFeedSecret" to webFeedSecret,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else if (!isValidWebTokenFormat(existingFeedSecret)) {
                batch.update(
                    shareWebConfigDoc(uid),
                    mapOf(
                        "webFeedSecret" to webFeedSecret,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            if (webSnapshotExists) {
                batch.update(
                    shareWebSnapshotDoc(uid, webFeedSecret),
                    mapOf(
                        "groupName" to groupName,
                        "universityName" to universityName,
                        "weekParityOffset" to parityOffset,
                        "lessons" to serializedLessons,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.set(
                    shareWebSnapshotDoc(uid, webFeedSecret),
                    mapOf(
                        "hostUserId" to uid,
                        "groupName" to groupName,
                        "universityName" to universityName,
                        "weekParityOffset" to parityOffset,
                        "lessons" to serializedLessons,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }

            batch.update(
                userDoc(uid),
                mapOf(
                    "shareKey" to newKey,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(newKey)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun disableScheduleShare(
        userId: String,
        currentShareKey: String
    ): Result<Unit> {
        val path = "scheduleShares/$userId"
        return try {
            val uid = requireUserId(userId)
            val hostSnap = shareHostDoc(uid).get(Source.SERVER).await()
            val keyToDelete = normalizeShareKey(
                currentShareKey.trim().ifBlank { hostSnap.getString("shareKey").orEmpty() }
            )
            val batch = db.batch()
            if (isValidShareKeyFormat(keyToDelete)) {
                val dirSnap = shareDirectoryDoc(keyToDelete).get(Source.SERVER).await()
                if (dirSnap.exists() && dirSnap.getString("hostUserId") == uid) {
                    batch.delete(shareDirectoryDoc(keyToDelete))
                }
            }
            if (hostSnap.exists()) {
                batch.update(
                    shareHostDoc(uid),
                    mapOf(
                        "active" to false,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.update(
                userDoc(uid),
                mapOf(
                    "shareKey" to "",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun publishSharedSnapshotIfActive(
        userId: String,
        profile: StudentProfile?,
        lessonsOverride: List<ScheduleLesson>? = null
    ): Result<Unit> {
        val path = "scheduleShares/$userId/snapshots/current"
        return try {
            val uid = requireUserId(userId)
            val hostSnap = shareHostDoc(uid).get().await()
            if (!hostSnap.exists() || hostSnap.getBoolean("active") != true) {
                return Result.success(Unit)
            }
            val lessons = lessonsOverride ?: lessonsCol(uid).get().await().toObjects(
                ScheduleLesson::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )
            val serializedLessons = serializeLessonsForSnapshot(lessons)
            val groupName = profile?.groupName?.trim().orEmpty()
                .ifBlank { hostSnap.getString("groupName").orEmpty() }
                .take(60)
            val universityName = profile?.universityName?.trim().orEmpty()
                .ifBlank { hostSnap.getString("universityName").orEmpty() }
                .take(150)
            val parityOffset = (profile?.weekParityOffset ?: hostSnap.getLong("weekParityOffset") ?: 0L)
                .coerceIn(0L, 1L)
            val snapExists = shareSnapshotDoc(uid).get().await().exists()
            val webConfigSnap = shareWebConfigDoc(uid).get().await()
            val webFeedSecret = webConfigSnap.getString("webFeedSecret").orEmpty()
                .takeIf { isValidWebTokenFormat(it) }
            val webSnapExists = if (webFeedSecret != null) {
                shareWebSnapshotDoc(uid, webFeedSecret).get().await().exists()
            } else {
                false
            }

            val batch = db.batch()
            if (snapExists) {
                batch.update(
                    shareSnapshotDoc(uid),
                    mapOf(
                        "groupName" to groupName,
                        "universityName" to universityName,
                        "weekParityOffset" to parityOffset,
                        "lessons" to serializedLessons,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.set(
                    shareSnapshotDoc(uid),
                    mapOf(
                        "hostUserId" to uid,
                        "groupName" to groupName,
                        "universityName" to universityName,
                        "weekParityOffset" to parityOffset,
                        "lessons" to serializedLessons,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            if (webFeedSecret != null) {
                if (webSnapExists) {
                    batch.update(
                        shareWebSnapshotDoc(uid, webFeedSecret),
                        mapOf(
                            "groupName" to groupName,
                            "universityName" to universityName,
                            "weekParityOffset" to parityOffset,
                            "lessons" to serializedLessons,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else {
                    batch.set(
                        shareWebSnapshotDoc(uid, webFeedSecret),
                        mapOf(
                            "hostUserId" to uid,
                            "groupName" to groupName,
                            "universityName" to universityName,
                            "weekParityOffset" to parityOffset,
                            "lessons" to serializedLessons,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }
            batch.update(
                shareHostDoc(uid),
                mapOf(
                    "groupName" to groupName,
                    "universityName" to universityName,
                    "weekParityOffset" to parityOffset,
                    "lastSyncedAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun createNamedIphoneClient(
        hostUserId: String,
        profile: StudentProfile?,
        currentLessons: List<ScheduleLesson>,
        recipientName: String
    ): Result<NamedIphoneExportHandle> {
        val path = "scheduleShares/$hostUserId/clients"
        return try {
            val uid = requireUserId(hostUserId)
            val cleanName = recipientName.trim().ifBlank { "iPhone" }.take(100)

            // Ensure host sharing is active with a valid shareKey, private/webConfig, and latest webSnapshot
            val existingHostSnap = shareHostDoc(uid).get(Source.SERVER).await()
            val activeShareKey = if (
                existingHostSnap.exists() &&
                existingHostSnap.getBoolean("active") == true &&
                isValidShareKeyFormat(existingHostSnap.getString("shareKey").orEmpty())
            ) {
                existingHostSnap.getString("shareKey").orEmpty()
            } else {
                enableOrRotateScheduleShare(
                    userId = uid,
                    profile = profile,
                    currentLessons = currentLessons,
                    rotateKey = false
                ).getOrThrow()
            }

            val webConfigSnap = shareWebConfigDoc(uid).get(Source.SERVER).await()
            val existingFeedSecret = webConfigSnap.getString("webFeedSecret").orEmpty()
            val webFeedSecret = if (isValidWebTokenFormat(existingFeedSecret)) {
                existingFeedSecret
            } else {
                generateSecureWebToken()
            }
            val webSnapExists = if (isValidWebTokenFormat(existingFeedSecret)) {
                shareWebSnapshotDoc(uid, webFeedSecret).get(Source.SERVER).await().exists()
            } else {
                false
            }

            val groupName = profile?.groupName?.trim().orEmpty()
                .ifBlank { existingHostSnap.getString("groupName").orEmpty() }
                .take(60)
            val universityName = profile?.universityName?.trim().orEmpty()
                .ifBlank { existingHostSnap.getString("universityName").orEmpty() }
                .take(150)
            val parityOffset = (profile?.weekParityOffset ?: existingHostSnap.getLong("weekParityOffset") ?: 0L)
                .coerceIn(0L, 1L)
            val serializedLessons = serializeLessonsForSnapshot(currentLessons)

            val clientId = generateWebClientId()
            val webToken = generateSecureWebToken()

            val batch = db.batch()
            if (!webConfigSnap.exists()) {
                batch.set(
                    shareWebConfigDoc(uid),
                    mapOf(
                        "hostUserId" to uid,
                        "webFeedSecret" to webFeedSecret,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else if (!isValidWebTokenFormat(existingFeedSecret)) {
                batch.update(
                    shareWebConfigDoc(uid),
                    mapOf(
                        "webFeedSecret" to webFeedSecret,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            if (webSnapExists) {
                batch.update(
                    shareWebSnapshotDoc(uid, webFeedSecret),
                    mapOf(
                        "groupName" to groupName,
                        "universityName" to universityName,
                        "weekParityOffset" to parityOffset,
                        "lessons" to serializedLessons,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            } else {
                batch.set(
                    shareWebSnapshotDoc(uid, webFeedSecret),
                    mapOf(
                        "hostUserId" to uid,
                        "groupName" to groupName,
                        "universityName" to universityName,
                        "weekParityOffset" to parityOffset,
                        "lessons" to serializedLessons,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.set(
                shareClientsCol(uid).document(clientId),
                mapOf(
                    "hostUserId" to uid,
                    "clientUserId" to clientId,
                    "shareKey" to activeShareKey,
                    "clientDisplayName" to cleanName,
                    "clientEmail" to "",
                    "clientType" to ShareClientType.IPHONE_HTML.name,
                    "webToken" to webToken,
                    "status" to ShareClientStatus.APPROVED.name,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                shareWebAccessCol(uid).document(webToken),
                mapOf(
                    "hostUserId" to uid,
                    "clientId" to clientId,
                    "webToken" to webToken,
                    "shareKey" to activeShareKey,
                    "status" to ShareClientStatus.APPROVED.name,
                    "feedSecret" to webFeedSecret,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(
                NamedIphoneExportHandle(
                    hostUserId = uid,
                    shareKey = activeShareKey,
                    clientId = clientId,
                    webToken = webToken,
                    recipientName = cleanName
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun approveShareClient(
        hostUserId: String,
        clientUserId: String,
        profile: StudentProfile? = null,
        currentLessons: List<ScheduleLesson>? = null
    ): Result<Unit> {
        val path = "scheduleShares/$hostUserId/clients/$clientUserId"
        return try {
            val uid = requireUserId(hostUserId)
            require(clientUserId.isNotBlank())
            val clientSnap = shareClientsCol(uid).document(clientUserId).get(Source.SERVER).await()
            if (!clientSnap.exists()) {
                return Result.failure(IllegalStateException("Заявка уже удалена или отменена."))
            }
            val clientType = ShareClientType.fromRaw(clientSnap.getString("clientType"))
            val webToken = clientSnap.getString("webToken").orEmpty()

            if (clientType == ShareClientType.IPHONE_HTML && isValidWebTokenFormat(webToken)) {
                val webConfigSnap = shareWebConfigDoc(uid).get(Source.SERVER).await()
                val existingFeedSecret = webConfigSnap.getString("webFeedSecret").orEmpty()
                val webFeedSecret = if (isValidWebTokenFormat(existingFeedSecret)) {
                    existingFeedSecret
                } else {
                    generateSecureWebToken()
                }
                val webSnapExists = if (isValidWebTokenFormat(existingFeedSecret)) {
                    shareWebSnapshotDoc(uid, webFeedSecret).get(Source.SERVER).await().exists()
                } else {
                    false
                }
                val hostSnap = shareHostDoc(uid).get(Source.SERVER).await()
                val lessonsToPublish = currentLessons ?: lessonsCol(uid).get().await().toObjects(
                    ScheduleLesson::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                val groupName = profile?.groupName?.trim().orEmpty()
                    .ifBlank { hostSnap.getString("groupName").orEmpty() }
                    .take(60)
                val universityName = profile?.universityName?.trim().orEmpty()
                    .ifBlank { hostSnap.getString("universityName").orEmpty() }
                    .take(150)
                val parityOffset = (profile?.weekParityOffset ?: hostSnap.getLong("weekParityOffset") ?: 0L)
                    .coerceIn(0L, 1L)
                val serializedLessons = serializeLessonsForSnapshot(lessonsToPublish)

                val batch = db.batch()
                if (!webConfigSnap.exists()) {
                    batch.set(
                        shareWebConfigDoc(uid),
                        mapOf(
                            "hostUserId" to uid,
                            "webFeedSecret" to webFeedSecret,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else if (!isValidWebTokenFormat(existingFeedSecret)) {
                    batch.update(
                        shareWebConfigDoc(uid),
                        mapOf(
                            "webFeedSecret" to webFeedSecret,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                if (webSnapExists) {
                    batch.update(
                        shareWebSnapshotDoc(uid, webFeedSecret),
                        mapOf(
                            "groupName" to groupName,
                            "universityName" to universityName,
                            "weekParityOffset" to parityOffset,
                            "lessons" to serializedLessons,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else {
                    batch.set(
                        shareWebSnapshotDoc(uid, webFeedSecret),
                        mapOf(
                            "hostUserId" to uid,
                            "groupName" to groupName,
                            "universityName" to universityName,
                            "weekParityOffset" to parityOffset,
                            "lessons" to serializedLessons,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                batch.update(
                    shareClientsCol(uid).document(clientUserId),
                    mapOf(
                        "status" to ShareClientStatus.APPROVED.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.update(
                    shareWebAccessCol(uid).document(webToken),
                    mapOf(
                        "status" to ShareClientStatus.APPROVED.name,
                        "feedSecret" to webFeedSecret,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.commit().await()
            } else {
                shareClientsCol(uid).document(clientUserId).update(
                    mapOf(
                        "status" to ShareClientStatus.APPROVED.name,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun removeShareClient(
        hostUserId: String,
        clientUserId: String,
        profile: StudentProfile? = null,
        currentLessons: List<ScheduleLesson>? = null
    ): Result<Unit> {
        val path = "scheduleShares/$hostUserId/clients/$clientUserId"
        return try {
            val uid = requireUserId(hostUserId)
            require(clientUserId.isNotBlank())
            val clientSnap = shareClientsCol(uid).document(clientUserId).get(Source.SERVER).await()
            val clientType = ShareClientType.fromRaw(clientSnap.getString("clientType"))
            val webToken = clientSnap.getString("webToken").orEmpty()

            if (clientType == ShareClientType.IPHONE_HTML || clientUserId.startsWith("web_")) {
                val webConfigSnap = shareWebConfigDoc(uid).get(Source.SERVER).await()
                val oldFeedSecret = webConfigSnap.getString("webFeedSecret").orEmpty()
                val newFeedSecret = generateSecureWebToken()
                val hostSnap = shareHostDoc(uid).get(Source.SERVER).await()
                val hostActive = hostSnap.exists() && hostSnap.getBoolean("active") == true
                val allWebAccess = shareWebAccessCol(uid).get(Source.SERVER).await().documents

                val batch = db.batch()
                batch.delete(shareClientsCol(uid).document(clientUserId))
                if (isValidWebTokenFormat(webToken)) {
                    batch.delete(shareWebAccessCol(uid).document(webToken))
                }
                if (webConfigSnap.exists()) {
                    batch.update(
                        shareWebConfigDoc(uid),
                        mapOf(
                            "webFeedSecret" to newFeedSecret,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else {
                    batch.set(
                        shareWebConfigDoc(uid),
                        mapOf(
                            "hostUserId" to uid,
                            "webFeedSecret" to newFeedSecret,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                if (isValidWebTokenFormat(oldFeedSecret)) {
                    batch.delete(shareWebSnapshotDoc(uid, oldFeedSecret))
                }
                if (hostActive) {
                    val lessonsToPublish = currentLessons ?: lessonsCol(uid).get().await().toObjects(
                        ScheduleLesson::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                    val groupName = profile?.groupName?.trim().orEmpty()
                        .ifBlank { hostSnap.getString("groupName").orEmpty() }
                        .take(60)
                    val universityName = profile?.universityName?.trim().orEmpty()
                        .ifBlank { hostSnap.getString("universityName").orEmpty() }
                        .take(150)
                    val parityOffset = (profile?.weekParityOffset ?: hostSnap.getLong("weekParityOffset") ?: 0L)
                        .coerceIn(0L, 1L)
                    batch.set(
                        shareWebSnapshotDoc(uid, newFeedSecret),
                        mapOf(
                            "hostUserId" to uid,
                            "groupName" to groupName,
                            "universityName" to universityName,
                            "weekParityOffset" to parityOffset,
                            "lessons" to serializeLessonsForSnapshot(lessonsToPublish),
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                // Rotate feedSecret for all remaining active APPROVED iPhone HTML clients
                for (accessDoc in allWebAccess) {
                    if (accessDoc.id == webToken) continue
                    if (accessDoc.getString("status") == ShareClientStatus.APPROVED.name) {
                        batch.update(
                            accessDoc.reference,
                            mapOf(
                                "feedSecret" to newFeedSecret,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                }
                batch.commit().await()
            } else {
                shareClientsCol(uid).document(clientUserId).delete().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun requestJoinScheduleByKey(
        clientUserId: String,
        rawKey: String,
        clientDisplayName: String,
        clientEmail: String,
        previousHostUserId: String = ""
    ): Result<Pair<String, String>> {
        val normalizedKey = normalizeShareKey(rawKey)
        val path = "shareDirectory/$normalizedKey"
        return try {
            val uid = requireUserId(clientUserId)
            require(isValidShareKeyFormat(normalizedKey)) {
                "Введите корректный ключ из 6–16 латинских букв и цифр."
            }
            val userSnap = userDoc(uid).get(Source.SERVER).await()
            if (!userSnap.exists()) {
                ensureProfileInitialized(
                    userId = uid,
                    displayName = clientDisplayName,
                    email = clientEmail
                ).getOrThrow()
            }

            val dirSnap = shareDirectoryDoc(normalizedKey).get(Source.SERVER).await()
            if (!dirSnap.exists() || dirSnap.getBoolean("active") != true) {
                return Result.failure(
                    IllegalStateException("Ключ доступа не найден или раздача отключена владельцем.")
                )
            }
            val hostUid = dirSnap.getString("hostUserId").orEmpty()
            if (hostUid.isBlank() || hostUid == uid) {
                return Result.failure(
                    IllegalStateException(
                        if (hostUid == uid) "Нельзя подключиться к собственному ключу."
                        else "Некорректная запись ключа на сервере."
                    )
                )
            }
            val hostDisplay = dirSnap.getString("hostDisplayName").orEmpty().ifBlank { "Пользователь" }
            val hostGroup = dirSnap.getString("groupName").orEmpty()
            val linkedLabel = if (hostGroup.isNotBlank()) "$hostDisplay ($hostGroup)" else hostDisplay

            // Detach previous connection if switching keys/hosts
            if (previousHostUserId.isNotBlank() && previousHostUserId != hostUid) {
                runCatching { shareClientsCol(previousHostUserId).document(uid).delete().await() }
            }
            // Recreate clean PENDING request if an old client doc existed for this host
            val existingClientDoc = shareClientsCol(hostUid).document(uid).get(Source.SERVER).await()
            if (existingClientDoc.exists()) {
                shareClientsCol(hostUid).document(uid).delete().await()
            }

            val safeName = clientDisplayName.trim().ifBlank { "Студент" }.take(100)
            val safeEmail = clientEmail.trim().take(150)

            val batch = db.batch()
            batch.set(
                shareClientsCol(hostUid).document(uid),
                mapOf(
                    "hostUserId" to hostUid,
                    "clientUserId" to uid,
                    "shareKey" to normalizedKey,
                    "clientDisplayName" to safeName,
                    "clientEmail" to safeEmail,
                    "status" to ShareClientStatus.PENDING.name,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.update(
                userDoc(uid),
                mapOf(
                    "linkedHostUserId" to hostUid,
                    "linkedHostName" to linkedLabel.take(120),
                    "linkedShareKey" to normalizedKey,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(hostUid to linkedLabel)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun disconnectFromSharedSchedule(
        clientUserId: String,
        hostUserId: String
    ): Result<Unit> {
        val path = "users/$clientUserId"
        return try {
            val uid = requireUserId(clientUserId)
            if (hostUserId.isNotBlank()) {
                runCatching {
                    shareClientsCol(hostUserId).document(uid).delete().await()
                }
            }
            userDoc(uid).update(
                mapOf(
                    "linkedHostUserId" to "",
                    "linkedHostName" to "",
                    "linkedShareKey" to "",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    private suspend fun generateUniqueShareKey(): String {
        repeat(6) {
            val candidate = generateRandomShareKey()
            val snap = shareDirectoryDoc(candidate).get(Source.SERVER).await()
            if (!snap.exists()) return candidate
        }
        return generateRandomShareKey(10)
    }

    private fun serializeLessonsForSnapshot(lessons: List<ScheduleLesson>): List<Map<String, Any>> {
        val timeRegex = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")
        val dateRegex = Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$")
        return lessons.take(200).mapNotNull { l ->
            val title = l.title.trim().take(150)
            if (title.isEmpty()) return@mapNotNull null
            val start = if (timeRegex.matches(l.startTime)) l.startTime else "08:00"
            val end = if (timeRegex.matches(l.endTime)) l.endTime else "09:30"
            val specificDate = l.specificDate.trim().takeIf { dateRegex.matches(it) }.orEmpty()
            mapOf(
                "title" to title,
                "lessonType" to LessonType.fromRaw(l.lessonType).name,
                "customLessonType" to l.customLessonType.trim().take(40),
                "dayOfWeek" to l.dayOfWeek.coerceIn(1L, 7L),
                "specificDate" to specificDate,
                "weekParity" to WeekParity.fromRaw(l.weekParity).name,
                "startTime" to start,
                "endTime" to end,
                "room" to l.room.trim().take(100),
                "teacher" to l.teacher.trim().take(120),
                "notes" to l.notes.trim().take(500),
                "source" to ScheduleSourceType.fromRaw(l.source).name,
                "externalUid" to l.externalUid.trim().take(128)
            )
        }
    }

    companion object {
        private const val SHARE_KEY_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private const val WEB_TOKEN_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        private val shareRandom = SecureRandom()

        fun normalizeShareKey(raw: String): String =
            raw.trim().uppercase(Locale.US).replace(Regex("[^A-Z0-9]"), "").take(16)

        fun isValidShareKeyFormat(key: String): Boolean =
            key.length in 6..16 && key.matches(Regex("^[A-Z0-9]{6,16}$"))

        fun isValidWebTokenFormat(token: String): Boolean =
            token.length in 24..64 && token.matches(Regex("^[a-zA-Z0-9]{24,64}$"))

        fun generateRandomShareKey(length: Int = 8): String = buildString(length) {
            repeat(length) {
                append(SHARE_KEY_ALPHABET[shareRandom.nextInt(SHARE_KEY_ALPHABET.length)])
            }
        }

        fun generateSecureWebToken(length: Int = 32): String = buildString(length) {
            repeat(length) {
                append(WEB_TOKEN_ALPHABET[shareRandom.nextInt(WEB_TOKEN_ALPHABET.length)])
            }
        }

        fun generateWebClientId(): String = "web_" + generateSecureWebToken(24)
    }
}
