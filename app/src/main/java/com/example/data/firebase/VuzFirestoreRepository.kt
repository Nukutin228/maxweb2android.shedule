package com.example.data.firebase

import android.content.Context
import com.example.R
import com.example.data.model.AssessmentType
import com.example.data.model.DeadlinePriority
import com.example.data.model.GradeRecord
import com.example.data.model.LessonType
import com.example.data.model.ScheduleLesson
import com.example.data.model.ScheduleSourceType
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
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest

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
            val parityName = WeekParity.fromRaw(lesson.weekParity).name
            val sourceName = ScheduleSourceType.fromRaw(lesson.source).name

            if (isCreate) {
                val docRef = lessonsCol(uid).document()
                path = docRef.path
                val payload = mapOf(
                    "userId" to uid,
                    "title" to cleanTitle,
                    "lessonType" to typeName,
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

            if (replaceMatchingDays && lessons.isNotEmpty()) {
                val targetDates = lessons.mapNotNull { l ->
                    l.specificDate.trim().takeIf { dateRegex.matches(it) }
                }.toSet()
                val targetDays = lessons.map { it.dayOfWeek.coerceIn(1L, 7L) }.toSet()
                val existingSnap = lessonsCol(uid).get().await()
                val docsToRemove = existingSnap.documents.filter { doc ->
                    val dow = doc.getLong("dayOfWeek") ?: -1L
                    val specDate = doc.getString("specificDate").orEmpty().trim()
                    when {
                        // Replace exact calendar dates without touching other weeks
                        specDate.isNotBlank() && specDate in targetDates -> true
                        // Clean up legacy undated duplicates on matching weekdays when replacing
                        specDate.isBlank() && dow in targetDays -> true
                        else -> false
                    }
                }
                var delBatch = db.batch()
                var delCount = 0
                for (doc in docsToRemove) {
                    delBatch.delete(doc.reference)
                    delCount++
                    if (delCount >= 400) {
                        delBatch.commit().await()
                        delBatch = db.batch()
                        delCount = 0
                    }
                }
                if (delCount > 0) {
                    delBatch.commit().await()
                }
            }

            val timeRegex = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")
            var batch = db.batch()
            var inBatch = 0
            var written = 0

            for (lesson in lessons.take(200)) {
                val title = lesson.title.trim().take(150)
                if (title.isEmpty()) continue
                val start = if (timeRegex.matches(lesson.startTime)) lesson.startTime else "08:00"
                val end = if (timeRegex.matches(lesson.endTime)) lesson.endTime else "09:30"
                val validSpecificDate = lesson.specificDate.trim().takeIf { dateRegex.matches(it) }.orEmpty()
                val docRef = lessonsCol(uid).document()
                val payload = mapOf(
                    "userId" to uid,
                    "title" to title,
                    "lessonType" to LessonType.fromRaw(lesson.lessonType).name,
                    "dayOfWeek" to lesson.dayOfWeek.coerceIn(1L, 7L),
                    "specificDate" to validSpecificDate,
                    "weekParity" to WeekParity.fromRaw(lesson.weekParity).name,
                    "startTime" to start,
                    "endTime" to end,
                    "room" to lesson.room.trim().take(100),
                    "teacher" to lesson.teacher.trim().take(120),
                    "notes" to lesson.notes.trim().take(500),
                    "source" to ScheduleSourceType.fromRaw(lesson.source).name,
                    "externalUid" to lesson.externalUid.trim().take(128),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                batch.set(docRef, payload)
                inBatch++
                written++
                if (inBatch >= 400) {
                    batch.commit().await()
                    batch = db.batch()
                    inBatch = 0
                }
            }
            if (inBatch > 0) {
                batch.commit().await()
            }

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
}
