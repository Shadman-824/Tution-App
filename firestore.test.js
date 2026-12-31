const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_01";
const BOB_UID = "bob_uid_02";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(offsetMs = 5000) {
  return new Date(Date.now() - offsetMs);
}

function makeProfile(uid, ts = pastDate()) {
  return {
    userId: uid,
    displayName: "Alice Tutor",
    homeAddress: "Dhanmondi 27, Dhaka",
    homeLat: 23.7511,
    homeLng: 90.3762,
    preferredSubjects: ["Math", "Physics"],
    preferredLevels: ["HSC", "O-Level"],
    minSalary: 6000,
    currency: "BDT",
    maxDistanceKm: 8.0,
    preferredDaysPerWeek: 4,
    preferredTiming: "Evening",
    tutorGenderPreference: "Any",
    trainingSummary: "Looking for Math & Physics within 8km of Dhanmondi.",
    matchThreshold: 65,
    metaConnected: false,
    notificationsEnabled: true,
    createdAt: ts,
    updatedAt: ts,
  };
}

function makeSource(uid, ts = pastDate()) {
  return {
    userId: uid,
    name: "Dhaka Tuition Hub",
    url: "https://www.facebook.com/groups/1234567890/",
    sourceType: "FACEBOOK_GROUP",
    packageName: "",
    fbGroupId: "1234567890",
    active: true,
    postCount: 0,
    createdAt: ts,
    updatedAt: ts,
  };
}

function makeMatch(uid, ts = pastDate()) {
  return {
    userId: uid,
    sourceId: "src_1",
    sourceName: "Dhaka Tuition Hub",
    sourceType: "FACEBOOK_GROUP",
    title: "HSC Physics & Math Tutor Needed",
    rawPostText: "Need tutor at Mohammadpur, 4 days/week, 8000 BDT. Call 01700000000",
    subjects: ["Physics", "Math"],
    studentLevel: "HSC 1st Year",
    salaryText: "8,000 BDT",
    salaryAmount: 8000,
    currency: "BDT",
    phoneNumbers: ["01700000000"],
    locationText: "Mohammadpur, Dhaka",
    jobLat: 23.7662,
    jobLng: 90.3589,
    distanceKm: 2.4,
    daysPerWeek: "4 days/week",
    timing: "Evening",
    matchScore: 92,
    suitable: true,
    matchReasons: ["Matches Physics & Math", "Within 8 km"],
    concerns: [],
    status: "NEW",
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

test("Unauthenticated users cannot read or write any user collections", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("users").doc(ALICE_UID).get());
  await assertFails(unauth.collection("users").doc(ALICE_UID).set(makeProfile(ALICE_UID)));
  await assertFails(unauth.collection("users").doc(ALICE_UID).collection("sources").get());
  await assertFails(unauth.collection("users").doc(ALICE_UID).collection("matches").get());
});

test("Owner can create and partially update profile; rejects ghost fields & future timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const profileRef = aliceDb.collection("users").doc(ALICE_UID);

  await assertSucceeds(profileRef.set(makeProfile(ALICE_UID)));
  await assertSucceeds(profileRef.update({
    minSalary: 7500,
    homeAddress: "Banani, Dhaka",
    updatedAt: pastDate(500),
  }));

  // Reject immutable createdAt modification
  await assertFails(profileRef.update({
    createdAt: pastDate(200),
    updatedAt: pastDate(200),
  }));

  // Reject future timestamp
  await assertFails(profileRef.update({
    minSalary: 8000,
    updatedAt: new Date(Date.now() + 120000),
  }));

  // Reject ghost field on update
  await assertFails(profileRef.update({
    isAdmin: true,
    updatedAt: pastDate(200),
  }));
});

test("Owner can CRUD sources, matches, chatMessages, and alerts; rejects cross-user access", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  const srcRef = aliceDb.collection("users").doc(ALICE_UID).collection("sources").doc("src_1");
  await assertSucceeds(srcRef.set(makeSource(ALICE_UID)));
  await assertSucceeds(srcRef.update({ active: false, postCount: 3, updatedAt: pastDate(500) }));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("sources").get());

  // Bob denied reading or modifying Alice's source
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("sources").doc("src_1").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("sources").doc("src_1").delete());

  // Reject @DocumentId "id" key inside payload
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("sources").doc("src_bad").set({
      ...makeSource(ALICE_UID),
      id: "src_bad",
    })
  );

  const matchRef = aliceDb.collection("users").doc(ALICE_UID).collection("matches").doc("m_1");
  await assertSucceeds(matchRef.set(makeMatch(ALICE_UID)));
  await assertSucceeds(matchRef.update({ status: "SAVED", updatedAt: pastDate(500) }));
  // Reject mutating matchScore via update
  await assertFails(matchRef.update({ matchScore: 99, updatedAt: pastDate(200) }));

  const msgRef = aliceDb.collection("users").doc(ALICE_UID).collection("chatMessages").doc("msg_1");
  await assertSucceeds(msgRef.set({
    userId: ALICE_UID,
    role: "USER",
    content: "I teach HSC Physics and Math from Dhanmondi, minimum 6000 BDT.",
    profileUpdated: false,
    createdAt: pastDate(500),
  }));
  await assertFails(msgRef.update({ content: "tampered" }));

  const alertRef = aliceDb.collection("users").doc(ALICE_UID).collection("alerts").doc("alt_1");
  await assertSucceeds(alertRef.set({
    userId: ALICE_UID,
    matchId: "m_1",
    title: "92% Match: HSC Physics",
    body: "8,000 BDT • 2.4 km away",
    matchScore: 92,
    seen: false,
    createdAt: pastDate(500),
  }));
  await assertSucceeds(alertRef.update({ seen: true }));
  await assertFails(alertRef.update({ title: "hijacked" }));
});
