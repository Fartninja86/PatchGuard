const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validProfilePayload(userId, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId,
    packageName: "com.example.sample",
    appName: "Sample App",
    versionName: "2.1.0",
    overallScore: 88,
    safetyVerdict: "Safe — Tunable",
    stabilityEstimate: "+10% crash resilience",
    performanceEstimate: "-14% wakeups",
    executiveSummary: "Well aligned with this device ABI and API level.",
    deviceCompatibilityNote: "Supports arm64-v8a natively.",
    riskFlags: ["Requests background sync permission"],
    actions: [
      {
        title: "Enable dexopt speed-profile",
        category: "Performance",
        impact: "High",
        description: "Pre-compile hot methods for faster startup.",
        isSafeAutomatic: true,
      },
    ],
    configSpecJson: '{"batteryMode":"optimized"}',
    deviceSummary: "Google Pixel 9 (API 35)",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validTerminalLogPayload(userId, overrides = {}) {
  return {
    userId,
    command: "uname -a",
    output: "Linux localhost 6.1.0 aarch64",
    mode: "LOCAL_SHELL",
    exitCode: 0,
    createdAt: new Date(Date.now() - 1000),
    ...overrides,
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

test("Unauthenticated users cannot read or write profiles or terminal logs", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(
    unauth.collection("users").doc(ALICE_UID).collection("profiles").get()
  );
  await assertFails(
    unauth
      .collection("users")
      .doc(ALICE_UID)
      .collection("profiles")
      .doc("com.example.sample")
      .set(validProfilePayload(ALICE_UID))
  );
  await assertFails(
    unauth.collection("users").doc(ALICE_UID).collection("terminal_logs").get()
  );
  await assertFails(
    unauth
      .collection("users")
      .doc(ALICE_UID)
      .collection("terminal_logs")
      .doc("log_1")
      .set(validTerminalLogPayload(ALICE_UID))
  );
});

test("Owner can create, read, list, partially update, and delete profiles", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const col = alice.collection("users").doc(ALICE_UID).collection("profiles");

  await assertSucceeds(
    col.doc("com.example.sample").set(validProfilePayload(ALICE_UID))
  );
  await assertSucceeds(col.get());
  await assertSucceeds(col.doc("com.example.sample").get());

  await assertSucceeds(
    col.doc("com.example.sample").update({
      overallScore: 93,
      safetyVerdict: "Safe & Optimal",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject ghost field shadow write
  await assertFails(
    col
      .doc("com.example.ghost")
      .set(validProfilePayload(ALICE_UID, { isVerified: true }))
  );

  // Reject @DocumentId 'id' written in payload
  await assertFails(
    col
      .doc("com.example.idfield")
      .set(validProfilePayload(ALICE_UID, { id: "com.example.idfield" }))
  );

  // Reject future timestamp tampering
  await assertFails(
    col
      .doc("com.example.future")
      .set(
        validProfilePayload(ALICE_UID, {
          createdAt: new Date(Date.now() + 60000),
        })
      )
  );

  // Reject immutable createdAt modification
  await assertFails(
    col.doc("com.example.sample").update({
      createdAt: new Date(Date.now() - 300),
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Reject invalid score bounds
  await assertFails(
    col.doc("com.example.sample").update({
      overallScore: 150,
      updatedAt: new Date(Date.now() - 200),
    })
  );

  await assertSucceeds(col.doc("com.example.sample").delete());
});

test("Cross-user access to profiles and terminal logs is denied", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("profiles")
      .doc("com.bob.app")
      .set(validProfilePayload(BOB_UID, { packageName: "com.bob.app" }));
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("terminal_logs")
      .doc("bob_log")
      .set(validTerminalLogPayload(BOB_UID));
  });

  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(
    alice
      .collection("users")
      .doc(BOB_UID)
      .collection("profiles")
      .doc("com.bob.app")
      .get()
  );
  await assertFails(
    alice.collection("users").doc(BOB_UID).collection("profiles").get()
  );
  await assertFails(
    alice
      .collection("users")
      .doc(BOB_UID)
      .collection("profiles")
      .doc("com.bob.app")
      .update({
        overallScore: 10,
        updatedAt: new Date(Date.now() - 500),
      })
  );
  await assertFails(
    alice
      .collection("users")
      .doc(BOB_UID)
      .collection("terminal_logs")
      .doc("bob_log")
      .get()
  );
});

test("Terminal logs allow valid create, list, delete and deny update or invalid mode", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const logs = alice
    .collection("users")
    .doc(ALICE_UID)
    .collection("terminal_logs");

  await assertSucceeds(
    logs.doc("log_1").set(validTerminalLogPayload(ALICE_UID))
  );
  await assertSucceeds(
    logs.doc("log_2").set(
      validTerminalLogPayload(ALICE_UID, {
        command: "cmd package compile -m speed-profile -f com.example.app",
        mode: "ADB_SCRIPT",
      })
    )
  );
  await assertSucceeds(logs.orderBy("createdAt", "desc").limit(50).get());

  // Invalid mode rejected
  await assertFails(
    logs
      .doc("log_bad")
      .set(validTerminalLogPayload(ALICE_UID, { mode: "ROOT_EXPLOIT" }))
  );

  // Updates forbidden (immutable log history)
  await assertFails(
    logs.doc("log_1").update({ output: "tampered" })
  );

  await assertSucceeds(logs.doc("log_1").delete());
});
