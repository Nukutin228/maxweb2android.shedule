const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_student_1";
const BOB_UID = "bob_student_2";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validProfile(uid, ts) {
  return {
    userId: uid,
    displayName: "Иван Петров",
    email: "ivan@example.com",
    universityName: "МГТУ им. Н.Э. Баумана",
    groupName: "ИУ7-52Б",
    subgroup: "1",
    maxUsername: "@ivan_bmstu",
    scheduleSourceUrl: "https://example.edu/schedule.ics",
    scheduleSourceType: "ICAL",
    portalUrl: "https://lks.bmstu.ru",
    weekParityOffset: 0,
    reminderMinutesBefore: 15,
    notificationsEnabled: true,
    muteWeekends: false,
    themeMode: "SYSTEM",
    onboardingCompleted: true,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validLesson(uid, ts) {
  return {
    userId: uid,
    title: "Алгоритмы и структуры данных",
    lessonType: "LECTURE",
    dayOfWeek: 1,
    specificDate: "",
    weekParity: "ALL",
    startTime: "09:00",
    endTime: "10:35",
    room: "ГУК 345",
    teacher: "Иванов И.И.",
    notes: "Принести конспект",
    source: "MANUAL",
    externalUid: "",
    createdAt: ts,
    updatedAt: ts,
  };
}

function validGrade(uid, ts) {
  return {
    userId: uid,
    subject: "Математический анализ",
    semester: 3,
    assessmentType: "EXAM",
    gradeLabel: "5",
    numericScore: 5,
    credits: 4,
    teacher: "Смирнов А.В.",
    dateLabel: "15.01.2026",
    createdAt: ts,
    updatedAt: ts,
  };
}

function validDeadline(uid, ts) {
  return {
    userId: uid,
    title: "Лабораторная работа №3",
    subject: "Операционные системы",
    dueDateMillis: Date.now() + 86400000,
    priority: "HIGH",
    completed: false,
    notes: "Загрузить отчёт в ЛК",
    createdAt: ts,
    updatedAt: ts,
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any collection", async () => {
  const db = testEnv.unauthenticatedContext().firestore();
  const ts = new Date(Date.now() - 2000);
  await assertFails(db.collection("users").doc(ALICE_UID).get());
  await assertFails(db.collection("users").doc(ALICE_UID).set(validProfile(ALICE_UID, ts)));
  await assertFails(db.collection("users").doc(ALICE_UID).collection("lessons").get());
  await assertFails(db.collection("users").doc(ALICE_UID).collection("grades").get());
  await assertFails(db.collection("users").doc(ALICE_UID).collection("deadlines").get());
});

test("Profile create, partial update, cross-user isolation, and ghost-field rejection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(validProfile(ALICE_UID, ts))
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());

  // Partial update allowed
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      maxUsername: "@ivan_updated",
      reminderMinutesBefore: 10,
      lastSyncedAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Cross-user read/write blocked
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      groupName: "HACKED",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Ghost field & immutable createdAt blocked
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Listing /users is blocked
  await assertFails(aliceDb.collection("users").get());
});

test("Lessons CRUD, list query, time validation, and @DocumentId rejection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = new Date(Date.now() - 5000);

  // Empty subcollection list works for owner
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("lessons").get());

  // Valid create
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("lessons").doc("lesson_1").set(
      validLesson(ALICE_UID, ts)
    )
  );

  // Partial update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("lessons").doc("lesson_1").update({
      room: "УЛК 512",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject extra `id` field (@DocumentId guard)
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("lessons").doc("lesson_2").set({
      id: "lesson_2",
      ...validLesson(ALICE_UID, ts),
    })
  );

  // Reject invalid time format & future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("lessons").doc("lesson_3").set({
      ...validLesson(ALICE_UID, ts),
      startTime: "9:00",
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("lessons").doc("lesson_4").set({
      ...validLesson(ALICE_UID, new Date(Date.now() + 60000)),
    })
  );

  // Cross-user isolation
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("lessons").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("lessons").doc("lesson_1").delete()
  );

  // Owner delete
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("lessons").doc("lesson_1").delete()
  );
});

test("Grades & Deadlines CRUD, partial toggle, and bounds enforcement", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = new Date(Date.now() - 5000);

  // Grades
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("grades").doc("grade_1").set(
      validGrade(ALICE_UID, ts)
    )
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("grades").get()
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("grades").doc("grade_1").update({
      gradeLabel: "Отлично",
      numericScore: 5,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("grades").doc("grade_bad").set({
      ...validGrade(ALICE_UID, ts),
      semester: 99,
    })
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("grades").get());

  // Deadlines
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("deadlines").doc("dl_1").set(
      validDeadline(ALICE_UID, ts)
    )
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("deadlines").doc("dl_1").update({
      completed: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("deadlines").doc("dl_1").update({
      completed: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("deadlines").doc("dl_1").delete()
  );
});
