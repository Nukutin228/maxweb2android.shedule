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

  // Partial update including customLessonType
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("lessons").doc("lesson_1").update({
      room: "УЛК 512",
      customLessonType: "Зачёт",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Create with customLessonType succeeds, oversized customLessonType fails
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("lessons").doc("lesson_custom").set({
      ...validLesson(ALICE_UID, ts),
      customLessonType: "Коллоквиум",
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("lessons").doc("lesson_custom_too_long").set({
      ...validLesson(ALICE_UID, ts),
      customLessonType: "А".repeat(41),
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

test("Legacy profile without sharing fields can still update sharing keys cleanly", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const legacy = validProfile(ALICE_UID, new Date(Date.now() - 20000));
    await context.firestore().collection("users").doc(ALICE_UID).set(legacy);
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      shareKey: "VUZ7K9M2",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      shareKey: "bad key!",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Schedule sharing: key lookup, pending approval gate, approved snapshot read, and host revocation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = new Date(Date.now() - 10000);
  const SHARE_KEY = "VUZ7K9M2";

  // 1. Alice (Host) creates shareDirectory, scheduleShares meta, and snapshot
  await assertSucceeds(
    aliceDb.collection("shareDirectory").doc(SHARE_KEY).set({
      shareKey: SHARE_KEY,
      hostUserId: ALICE_UID,
      hostDisplayName: "Алиса",
      groupName: "С261-02",
      universityName: "КГАУ",
      active: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    aliceDb.collection("scheduleShares").doc(ALICE_UID).set({
      hostUserId: ALICE_UID,
      shareKey: SHARE_KEY,
      hostDisplayName: "Алиса",
      universityName: "КГАУ",
      groupName: "С261-02",
      weekParityOffset: 0,
      active: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    aliceDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("snapshots")
      .doc("current")
      .set({
        hostUserId: ALICE_UID,
        groupName: "С261-02",
        universityName: "КГАУ",
        weekParityOffset: 0,
        lessons: [
          {
            title: "Физика",
            lessonType: "LAB",
            dayOfWeek: 5,
            specificDate: "2026-11-20",
            weekParity: "ALL",
            startTime: "13:50",
            endTime: "15:20",
            room: "3 • ауд. 6а",
            teacher: "Смирнов С.Г.",
            notes: "",
            source: "JSON",
            externalUid: "l1",
          },
        ],
        createdAt: ts,
        updatedAt: ts,
      })
  );

  // 2. Bob cannot list all shareDirectory keys or impersonate Alice
  await assertFails(bobDb.collection("shareDirectory").get());
  await assertSucceeds(bobDb.collection("shareDirectory").doc(SHARE_KEY).get());
  await assertFails(
    bobDb.collection("shareDirectory").doc("HACKED99").set({
      shareKey: "HACKED99",
      hostUserId: ALICE_UID,
      hostDisplayName: "Fake",
      groupName: "G1",
      universityName: "U1",
      active: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // 3. Bob cannot self-approve or connect with a forged key
  await assertFails(
    bobDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("clients")
      .doc(BOB_UID)
      .set({
        hostUserId: ALICE_UID,
        clientUserId: BOB_UID,
        shareKey: SHARE_KEY,
        clientDisplayName: "Боб",
        clientEmail: "bob@example.com",
        status: "APPROVED",
        createdAt: ts,
        updatedAt: ts,
      })
  );
  await assertFails(
    bobDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("clients")
      .doc(BOB_UID)
      .set({
        hostUserId: ALICE_UID,
        clientUserId: BOB_UID,
        shareKey: "WRONGKEY",
        clientDisplayName: "Боб",
        clientEmail: "bob@example.com",
        status: "PENDING",
        createdAt: ts,
        updatedAt: ts,
      })
  );

  // 4. Bob creates valid PENDING connection request
  await assertSucceeds(
    bobDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("clients")
      .doc(BOB_UID)
      .set({
        hostUserId: ALICE_UID,
        clientUserId: BOB_UID,
        shareKey: SHARE_KEY,
        clientDisplayName: "Боб",
        clientEmail: "bob@example.com",
        status: "PENDING",
        createdAt: ts,
        updatedAt: ts,
      })
  );

  // While PENDING, Bob CANNOT read Alice's schedule share or snapshot or private user doc
  await assertFails(bobDb.collection("scheduleShares").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("scheduleShares").doc(ALICE_UID).collection("snapshots").doc("current").get()
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());

  // 5. Alice lists clients and approves Bob
  await assertSucceeds(
    aliceDb.collection("scheduleShares").doc(ALICE_UID).collection("clients").get()
  );
  await assertSucceeds(
    aliceDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("clients")
      .doc(BOB_UID)
      .update({
        status: "APPROVED",
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  // 6. Approved Bob CAN read scheduleShares meta & snapshot, CANNOT write host data or read /users/Alice
  await assertSucceeds(bobDb.collection("scheduleShares").doc(ALICE_UID).get());
  await assertSucceeds(
    bobDb.collection("scheduleShares").doc(ALICE_UID).collection("snapshots").doc("current").get()
  );
  await assertFails(
    bobDb.collection("scheduleShares").doc(ALICE_UID).collection("snapshots").doc("current").delete()
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("lessons").get());

  // 7. Alice removes Bob -> Bob immediately loses access
  await assertSucceeds(
    aliceDb.collection("scheduleShares").doc(ALICE_UID).collection("clients").doc(BOB_UID).delete()
  );
  await assertFails(bobDb.collection("scheduleShares").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("scheduleShares").doc(ALICE_UID).collection("snapshots").doc("current").get()
  );
});

test("iPhone HTML live sharing: Named export, Universal key-join, approval, secret rotation & revocation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const anonDb = testEnv.unauthenticatedContext().firestore();
  const ts = new Date(Date.now() - 10000);

  const SHARE_KEY = "IPH8M3K2";
  const FEED_SECRET_1 = "FeedSecretAlpha1234567890abcdef12";
  const FEED_SECRET_2 = "FeedSecretBeta9876543210zyxwvut99";
  const NAMED_CLIENT_ID = "web_NamedClient1234567890abcd";
  const NAMED_TOKEN = "NamedToken1234567890abcdef123456";
  const JOIN_CLIENT_ID = "web_JoinClient1234567890efgh";
  const JOIN_TOKEN = "JoinToken1234567890abcdef9876543";

  // 1. Alice enables sharing + private/webConfig + webSnapshots/{FEED_SECRET_1}
  await assertSucceeds(
    aliceDb.collection("shareDirectory").doc(SHARE_KEY).set({
      shareKey: SHARE_KEY,
      hostUserId: ALICE_UID,
      hostDisplayName: "Алиса",
      groupName: "С261-02",
      universityName: "КГАУ",
      active: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    aliceDb.collection("scheduleShares").doc(ALICE_UID).set({
      hostUserId: ALICE_UID,
      shareKey: SHARE_KEY,
      hostDisplayName: "Алиса",
      universityName: "КГАУ",
      groupName: "С261-02",
      weekParityOffset: 0,
      active: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    aliceDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("private")
      .doc("webConfig")
      .set({
        hostUserId: ALICE_UID,
        webFeedSecret: FEED_SECRET_1,
        createdAt: ts,
        updatedAt: ts,
      })
  );
  await assertSucceeds(
    aliceDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("webSnapshots")
      .doc(FEED_SECRET_1)
      .set({
        hostUserId: ALICE_UID,
        groupName: "С261-02",
        universityName: "КГАУ",
        weekParityOffset: 0,
        lessons: [
          {
            title: "Высшая математика",
            lessonType: "LECTURE",
            dayOfWeek: 1,
            specificDate: "2026-11-23",
            weekParity: "ALL",
            startTime: "09:40",
            endTime: "11:10",
            room: "2 • ауд. 26",
            teacher: "Иванов И.И.",
            notes: "",
            source: "JSON",
            externalUid: "l1",
          },
        ],
        createdAt: ts,
        updatedAt: ts,
      })
  );

  // Private webConfig is strictly host-only; listing webSnapshots/webAccess/shareDirectory is blocked for unauth
  await assertFails(
    bobDb.collection("scheduleShares").doc(ALICE_UID).collection("private").doc("webConfig").get()
  );
  await assertFails(
    anonDb.collection("scheduleShares").doc(ALICE_UID).collection("private").doc("webConfig").get()
  );
  await assertFails(anonDb.collection("shareDirectory").get());
  await assertFails(
    anonDb.collection("scheduleShares").doc(ALICE_UID).collection("webAccess").get()
  );
  await assertFails(
    anonDb.collection("scheduleShares").doc(ALICE_UID).collection("webSnapshots").get()
  );

  // Unauthenticated exact-key lookup succeeds for active key, fails for missing key
  await assertSucceeds(anonDb.collection("shareDirectory").doc(SHARE_KEY).get());
  await assertFails(anonDb.collection("shareDirectory").doc("NOKEY999").get());

  // 2. Named iPhone HTML export: Host creates APPROVED client + webAccess atomically
  const namedBatch = aliceDb.batch();
  namedBatch.set(
    aliceDb.collection("scheduleShares").doc(ALICE_UID).collection("clients").doc(NAMED_CLIENT_ID),
    {
      hostUserId: ALICE_UID,
      clientUserId: NAMED_CLIENT_ID,
      shareKey: SHARE_KEY,
      clientDisplayName: "Катя (iPhone)",
      clientEmail: "",
      clientType: "IPHONE_HTML",
      webToken: NAMED_TOKEN,
      status: "APPROVED",
      createdAt: ts,
      updatedAt: ts,
    }
  );
  namedBatch.set(
    aliceDb.collection("scheduleShares").doc(ALICE_UID).collection("webAccess").doc(NAMED_TOKEN),
    {
      hostUserId: ALICE_UID,
      clientId: NAMED_CLIENT_ID,
      webToken: NAMED_TOKEN,
      shareKey: SHARE_KEY,
      status: "APPROVED",
      feedSecret: FEED_SECRET_1,
      createdAt: ts,
      updatedAt: ts,
    }
  );
  await assertSucceeds(namedBatch.commit());

  // Unauthenticated iPhone with NAMED_TOKEN can read its webAccess ticket & current webSnapshot
  await assertSucceeds(
    anonDb.collection("scheduleShares").doc(ALICE_UID).collection("webAccess").doc(NAMED_TOKEN).get()
  );
  await assertSucceeds(
    anonDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("webSnapshots")
      .doc(FEED_SECRET_1)
      .get()
  );
  // Cannot tamper with webAccess or webSnapshots or read private users
  await assertFails(
    anonDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("webAccess")
      .doc(NAMED_TOKEN)
      .delete()
  );
  await assertFails(anonDb.collection("users").doc(ALICE_UID).get());

  // 3. Universal Empty iPhone HTML: non-atomic single doc create & self-approval MUST FAIL
  await assertFails(
    anonDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("clients")
      .doc(JOIN_CLIENT_ID)
      .set({
        hostUserId: ALICE_UID,
        clientUserId: JOIN_CLIENT_ID,
        shareKey: SHARE_KEY,
        clientDisplayName: "Дима",
        clientEmail: "",
        clientType: "IPHONE_HTML",
        webToken: JOIN_TOKEN,
        status: "PENDING",
        createdAt: ts,
        updatedAt: ts,
      })
  );

  const selfApproveBatch = anonDb.batch();
  selfApproveBatch.set(
    anonDb.collection("scheduleShares").doc(ALICE_UID).collection("clients").doc(JOIN_CLIENT_ID),
    {
      hostUserId: ALICE_UID,
      clientUserId: JOIN_CLIENT_ID,
      shareKey: SHARE_KEY,
      clientDisplayName: "Хакер",
      clientEmail: "",
      clientType: "IPHONE_HTML",
      webToken: JOIN_TOKEN,
      status: "APPROVED",
      createdAt: ts,
      updatedAt: ts,
    }
  );
  selfApproveBatch.set(
    anonDb.collection("scheduleShares").doc(ALICE_UID).collection("webAccess").doc(JOIN_TOKEN),
    {
      hostUserId: ALICE_UID,
      clientId: JOIN_CLIENT_ID,
      webToken: JOIN_TOKEN,
      shareKey: SHARE_KEY,
      status: "APPROVED",
      feedSecret: FEED_SECRET_1,
      createdAt: ts,
      updatedAt: ts,
    }
  );
  await assertFails(selfApproveBatch.commit());

  // Valid atomic PENDING join batch succeeds
  const validJoinBatch = anonDb.batch();
  validJoinBatch.set(
    anonDb.collection("scheduleShares").doc(ALICE_UID).collection("clients").doc(JOIN_CLIENT_ID),
    {
      hostUserId: ALICE_UID,
      clientUserId: JOIN_CLIENT_ID,
      shareKey: SHARE_KEY,
      clientDisplayName: "Дима",
      clientEmail: "",
      clientType: "IPHONE_HTML",
      webToken: JOIN_TOKEN,
      status: "PENDING",
      createdAt: ts,
      updatedAt: ts,
    }
  );
  validJoinBatch.set(
    anonDb.collection("scheduleShares").doc(ALICE_UID).collection("webAccess").doc(JOIN_TOKEN),
    {
      hostUserId: ALICE_UID,
      clientId: JOIN_CLIENT_ID,
      webToken: JOIN_TOKEN,
      shareKey: SHARE_KEY,
      status: "PENDING",
      feedSecret: "",
      createdAt: ts,
      updatedAt: ts,
    }
  );
  await assertSucceeds(validJoinBatch.commit());

  // Pending iPhone can poll its own webAccess ticket (status PENDING, feedSecret "")
  await assertSucceeds(
    anonDb.collection("scheduleShares").doc(ALICE_UID).collection("webAccess").doc(JOIN_TOKEN).get()
  );

  // 4. Host approves Universal iPhone client -> updates client + webAccess with FEED_SECRET_1
  const approveTs = new Date(Date.now() - 2000);
  const approveBatch = aliceDb.batch();
  approveBatch.update(
    aliceDb.collection("scheduleShares").doc(ALICE_UID).collection("clients").doc(JOIN_CLIENT_ID),
    {
      status: "APPROVED",
      updatedAt: approveTs,
    }
  );
  approveBatch.update(
    aliceDb.collection("scheduleShares").doc(ALICE_UID).collection("webAccess").doc(JOIN_TOKEN),
    {
      status: "APPROVED",
      feedSecret: FEED_SECRET_1,
      updatedAt: approveTs,
    }
  );
  await assertSucceeds(approveBatch.commit());
  await assertSucceeds(
    anonDb.collection("scheduleShares").doc(ALICE_UID).collection("webAccess").doc(JOIN_TOKEN).get()
  );

  // 5. Host revokes NAMED_CLIENT_ID and rotates webFeedSecret -> FEED_SECRET_2
  const rotateTs = new Date(Date.now() - 1000);
  const revokeBatch = aliceDb.batch();
  revokeBatch.delete(
    aliceDb.collection("scheduleShares").doc(ALICE_UID).collection("clients").doc(NAMED_CLIENT_ID)
  );
  revokeBatch.delete(
    aliceDb.collection("scheduleShares").doc(ALICE_UID).collection("webAccess").doc(NAMED_TOKEN)
  );
  revokeBatch.update(
    aliceDb.collection("scheduleShares").doc(ALICE_UID).collection("private").doc("webConfig"),
    {
      webFeedSecret: FEED_SECRET_2,
      updatedAt: rotateTs,
    }
  );
  revokeBatch.delete(
    aliceDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("webSnapshots")
      .doc(FEED_SECRET_1)
  );
  revokeBatch.set(
    aliceDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("webSnapshots")
      .doc(FEED_SECRET_2),
    {
      hostUserId: ALICE_UID,
      groupName: "С261-02",
      universityName: "КГАУ",
      weekParityOffset: 0,
      lessons: [],
      createdAt: rotateTs,
      updatedAt: rotateTs,
    }
  );
  revokeBatch.update(
    aliceDb.collection("scheduleShares").doc(ALICE_UID).collection("webAccess").doc(JOIN_TOKEN),
    {
      feedSecret: FEED_SECRET_2,
      updatedAt: rotateTs,
    }
  );
  await assertSucceeds(revokeBatch.commit());

  // Revoked iPhone immediately loses access to both its webAccess ticket AND the old webSnapshot
  await assertFails(
    anonDb.collection("scheduleShares").doc(ALICE_UID).collection("webAccess").doc(NAMED_TOKEN).get()
  );
  await assertFails(
    anonDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("webSnapshots")
      .doc(FEED_SECRET_1)
      .get()
  );
  // Remaining approved iPhone client (JOIN_TOKEN) still reads its updated ticket and new webSnapshot
  await assertSucceeds(
    anonDb.collection("scheduleShares").doc(ALICE_UID).collection("webAccess").doc(JOIN_TOKEN).get()
  );
  await assertSucceeds(
    anonDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("webSnapshots")
      .doc(FEED_SECRET_2)
      .get()
  );

  // 6. Disabling sharing immediately blocks all remaining iPhone clients
  await assertSucceeds(
    aliceDb.collection("scheduleShares").doc(ALICE_UID).update({
      active: false,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    anonDb.collection("scheduleShares").doc(ALICE_UID).collection("webAccess").doc(JOIN_TOKEN).get()
  );
  await assertFails(
    anonDb
      .collection("scheduleShares")
      .doc(ALICE_UID)
      .collection("webSnapshots")
      .doc(FEED_SECRET_2)
      .get()
  );
});


