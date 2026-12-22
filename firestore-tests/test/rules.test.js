/**
 * Firestore Security Rules emulator test suite for ScrollGuard's parental-control feature.
 *
 * Covers the allow/deny matrix required by ScrollGuard_Parental_Control_MVP.md Part E.3 / H:
 * valid parent, unrelated parent, the child, unauthenticated user, malicious child attempting
 * parent-field writes, and expired/reused pairing codes — plus the specific hijack/enumeration/
 * bootstrap holes found and fixed during the production-readiness audit (see AUDIT_PROGRESS.md
 * seed leads 1 and 2, and the "config/current bootstrap" finding).
 *
 * Run via `npm test` from this directory, against a running Firestore emulator
 * (`firebase emulators:exec "npm --prefix firestore-tests test"` from the repo root, or start
 * the emulator separately and just `npm test` here while it's up).
 */
const fs = require("fs");
const path = require("path");
const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const {
  doc,
  getDoc,
  getDocs,
  setDoc,
  updateDoc,
  deleteDoc,
  collection,
  serverTimestamp,
  Timestamp,
} = require("firebase/firestore");

const PROJECT_ID = "scrollguard-rules-test";
const PARENT_UID = "parent-uid-1";
const CHILD_UID = "child-uid-1";
const OTHER_UID = "unrelated-uid-1";
const FAMILY_ID = "family-1";
const CODE = "ABC234";

let testEnv;

function future(ms) {
  return Timestamp.fromMillis(Date.now() + ms);
}

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules: fs.readFileSync(path.resolve(__dirname, "../../firestore.rules"), "utf8"),
      host: "127.0.0.1",
      port: 8080,
    },
  });
});

after(async () => {
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  await testEnv.clearFirestore();
});

/** Seeds a family doc bypassing rules, as tests that assume pre-existing state need. */
async function seedFamily({ parentUid = null, childUid = CHILD_UID, familyId = FAMILY_ID } = {}) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(doc(ctx.firestore(), `families/${familyId}`), {
      parentUid,
      childUid,
      childDeviceName: "Test Phone",
      createdAt: serverTimestamp(),
    });
  });
}

async function seedPairingCode({
  code = CODE,
  familyId = FAMILY_ID,
  consumed = false,
  expiresInMs = 5 * 60 * 1000,
  parentUid = null,
} = {}) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(doc(ctx.firestore(), `pairing/${code}`), {
      familyId,
      parentUid,
      createdAt: serverTimestamp(),
      expiresAt: future(expiresInMs),
      consumed,
    });
  });
}

async function seedConfig({ familyId = FAMILY_ID, enabled = false } = {}) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(doc(ctx.firestore(), `families/${familyId}/config/current`), {
      enabled,
      configVersion: 0,
      updatedAt: serverTimestamp(),
    });
  });
}

describe("pairing/{code}", () => {
  it("lets a child create a pairing code only for a family it owns as childUid", async () => {
    await seedFamily({ parentUid: null, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertSucceeds(
      setDoc(doc(childDb, `pairing/${CODE}`), {
        familyId: FAMILY_ID,
        parentUid: null,
        createdAt: serverTimestamp(),
        expiresAt: future(300000),
        consumed: false,
      })
    );
  });

  it("[fixed hole] denies creating a pairing code for a family the caller does not own", async () => {
    await seedFamily({ parentUid: null, childUid: CHILD_UID });
    const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertFails(
      setDoc(doc(otherDb, `pairing/${CODE}`), {
        familyId: FAMILY_ID,
        parentUid: null,
        createdAt: serverTimestamp(),
        expiresAt: future(300000),
        consumed: false,
      })
    );
  });

  it("denies an unauthenticated client from creating a pairing code", async () => {
    await seedFamily({ parentUid: null, childUid: CHILD_UID });
    const anonDb = testEnv.unauthenticatedContext().firestore();
    await assertFails(
      setDoc(doc(anonDb, `pairing/${CODE}`), {
        familyId: FAMILY_ID,
        parentUid: null,
        createdAt: serverTimestamp(),
        expiresAt: future(300000),
        consumed: false,
      })
    );
  });

  it("lets an authenticated client GET a pairing code it already knows", async () => {
    await seedFamily();
    await seedPairingCode();
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertSucceeds(getDoc(doc(parentDb, `pairing/${CODE}`)));
  });

  it("[fixed hole] denies LISTING the pairing collection — codes cannot be enumerated", async () => {
    await seedFamily();
    await seedPairingCode();
    const someoneDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertFails(getDocs(collection(someoneDb, "pairing")));
  });

  it("lets a parent claim an unconsumed, unexpired code (consumed+parentUid only)", async () => {
    await seedFamily({ parentUid: null });
    await seedPairingCode();
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertSucceeds(
      updateDoc(doc(parentDb, `pairing/${CODE}`), { consumed: true, parentUid: PARENT_UID })
    );
  });

  it("[fixed hole] denies a claim update that smuggles in other field changes", async () => {
    await seedFamily({ parentUid: null });
    await seedPairingCode();
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertFails(
      updateDoc(doc(parentDb, `pairing/${CODE}`), {
        consumed: true,
        parentUid: PARENT_UID,
        familyId: "some-other-family",
      })
    );
  });

  it("denies re-claiming an already-consumed code", async () => {
    await seedFamily({ parentUid: PARENT_UID });
    await seedPairingCode({ consumed: true, parentUid: PARENT_UID });
    const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertFails(
      updateDoc(doc(otherDb, `pairing/${CODE}`), { consumed: true, parentUid: OTHER_UID })
    );
  });

  it("denies claiming an expired code", async () => {
    await seedFamily({ parentUid: null });
    await seedPairingCode({ expiresInMs: -1000 });
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertFails(
      updateDoc(doc(parentDb, `pairing/${CODE}`), { consumed: true, parentUid: PARENT_UID })
    );
  });

  it("lets anyone delete an expired code (cleanup)", async () => {
    await seedFamily();
    await seedPairingCode({ expiresInMs: -1000 });
    const someoneDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertSucceeds(deleteDoc(doc(someoneDb, `pairing/${CODE}`)));
  });

  it("denies an unrelated user deleting a still-valid, unconsumed code", async () => {
    await seedFamily();
    await seedPairingCode();
    const someoneDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertFails(deleteDoc(doc(someoneDb, `pairing/${CODE}`)));
  });

  it("lets the owning child delete their own still-valid, unclaimed code (regenerate/unpair cleanup)", async () => {
    await seedFamily({ parentUid: null, childUid: CHILD_UID });
    await seedPairingCode();
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertSucceeds(deleteDoc(doc(childDb, `pairing/${CODE}`)));
  });
});

describe("families/{familyId}", () => {
  it("lets a child create its own family doc with parentUid null", async () => {
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertSucceeds(
      setDoc(doc(childDb, `families/${FAMILY_ID}`), {
        childUid: CHILD_UID,
        parentUid: null,
        childDeviceName: "Phone",
        createdAt: serverTimestamp(),
      })
    );
  });

  it("[fixed hole] denies a child self-assigning a parentUid at creation", async () => {
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertFails(
      setDoc(doc(childDb, `families/${FAMILY_ID}`), {
        childUid: CHILD_UID,
        parentUid: OTHER_UID,
        childDeviceName: "Phone",
        createdAt: serverTimestamp(),
      })
    );
  });

  it("denies creating a family doc claiming someone else's childUid", async () => {
    const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertFails(
      setDoc(doc(otherDb, `families/${FAMILY_ID}`), {
        childUid: CHILD_UID,
        parentUid: null,
        childDeviceName: "Phone",
        createdAt: serverTimestamp(),
      })
    );
  });

  it("lets the parent and child read the family doc; denies an unrelated user", async () => {
    await seedFamily({ parentUid: PARENT_UID });
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertSucceeds(getDoc(doc(parentDb, `families/${FAMILY_ID}`)));
    await assertSucceeds(getDoc(doc(childDb, `families/${FAMILY_ID}`)));
    await assertFails(getDoc(doc(otherDb, `families/${FAMILY_ID}`)));
  });

  it("denies an unauthenticated user reading a family doc", async () => {
    await seedFamily({ parentUid: PARENT_UID });
    const anonDb = testEnv.unauthenticatedContext().firestore();
    await assertFails(getDoc(doc(anonDb, `families/${FAMILY_ID}`)));
  });

  it("lets the claiming parent perform the one-time initial bind (Case 1)", async () => {
    // [core v5] the bind is only valid together with consuming the family's current code,
    // exactly as PairingManager.claimPairingCode's transaction does.
    const { writeBatch } = require("firebase/firestore");
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), `families/${FAMILY_ID}`), {
        parentUid: null, childUid: CHILD_UID, childDeviceName: "Test Phone", currentPairingCode: CODE,
      });
    });
    await seedPairingCode();
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    const batch = writeBatch(parentDb);
    batch.update(doc(parentDb, `pairing/${CODE}`), { consumed: true, parentUid: PARENT_UID });
    batch.update(doc(parentDb, `families/${FAMILY_ID}`), { parentUid: PARENT_UID });
    await assertSucceeds(batch.commit());
  });

  it("denies the initial-claim update if it also changes childUid", async () => {
    await seedFamily({ parentUid: null });
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertFails(
      updateDoc(doc(parentDb, `families/${FAMILY_ID}`), { parentUid: PARENT_UID, childUid: PARENT_UID })
    );
  });

  it("[CRITICAL fixed hole] denies an already-paired CHILD rewriting parentUid (family hijack)", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertFails(updateDoc(doc(childDb, `families/${FAMILY_ID}`), { parentUid: OTHER_UID }));
  });

  it("[CRITICAL fixed hole] denies an already-paired PARENT rewriting childUid (family hijack)", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertFails(updateDoc(doc(parentDb, `families/${FAMILY_ID}`), { childUid: OTHER_UID }));
  });

  it("lets the child update only its own device name after pairing", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertSucceeds(
      updateDoc(doc(childDb, `families/${FAMILY_ID}`), { childDeviceName: "New Phone Name" })
    );
  });

  it("denies the parent updating the child's device name (not parent-owned)", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertFails(
      updateDoc(doc(parentDb, `families/${FAMILY_ID}`), { childDeviceName: "Renamed By Parent" })
    );
  });

  it("lets the parent delete (unpair) the family doc", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertSucceeds(deleteDoc(doc(parentDb, `families/${FAMILY_ID}`)));
  });

  it("[fixed hole] denies the child unilaterally deleting the family doc — a child could " +
     "previously destroy the parent's own record with zero consent; ending pairing now " +
     "requires a requests/{id} UNPAIR request the parent approves", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertFails(deleteDoc(doc(childDb, `families/${FAMILY_ID}`)));
  });

  it("denies an unrelated user deleting a family doc", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertFails(deleteDoc(doc(otherDb, `families/${FAMILY_ID}`)));
  });
});

describe("families/{familyId}/config/current (parent-owned, child bootstraps once)", () => {
  it("[fixed bug] lets the CHILD bootstrap the initial disabled config stub pre-pairing", async () => {
    await seedFamily({ parentUid: null, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertSucceeds(
      setDoc(doc(childDb, `families/${FAMILY_ID}/config/current`), {
        enabled: false,
        configVersion: 0,
        updatedAt: serverTimestamp(),
      })
    );
  });

  it("denies the child bootstrapping the config stub already enabled", async () => {
    await seedFamily({ parentUid: null, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertFails(
      setDoc(doc(childDb, `families/${FAMILY_ID}/config/current`), {
        enabled: true,
        configVersion: 0,
        updatedAt: serverTimestamp(),
      })
    );
  });

  it("[fixed hole] denies the child bootstrapping the config stub with a forged configVersion", async () => {
    await seedFamily({ parentUid: null, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertFails(
      setDoc(doc(childDb, `families/${FAMILY_ID}/config/current`), {
        enabled: false,
        configVersion: 999,
        updatedAt: serverTimestamp(),
      })
    );
  });

  it("[malicious child attempting a parent-field write] denies the child updating config/current once it exists", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    await seedConfig();
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertFails(updateDoc(doc(childDb, `families/${FAMILY_ID}/config/current`), { enabled: true }));
  });

  it("lets the parent write config/current", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    await seedConfig();
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertSucceeds(updateDoc(doc(parentDb, `families/${FAMILY_ID}/config/current`), { enabled: true }));
  });

  it("denies an unrelated user writing config/current", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    await seedConfig();
    const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertFails(updateDoc(doc(otherDb, `families/${FAMILY_ID}/config/current`), { enabled: true }));
  });

  it("lets the parent write a per-app restriction; denies the child", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    await seedConfig();
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertSucceeds(
      setDoc(doc(parentDb, `families/${FAMILY_ID}/config/current/apps/com.instagram.android`), {
        enabled: true,
        label: "Instagram",
        allowanceSeconds: 3600,
      })
    );
    await assertFails(
      setDoc(doc(childDb, `families/${FAMILY_ID}/config/current/apps/com.tiktok.android`), {
        enabled: true,
        label: "TikTok",
        allowanceSeconds: 3600,
      })
    );
  });
});

describe("families/{familyId}/status/current and catalog/current (child-owned)", () => {
  it("lets the child write status; [malicious parent attempting a child-field write] denies the parent", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertSucceeds(
      setDoc(doc(childDb, `families/${FAMILY_ID}/status/current`), {
        consumedEpochDay: 0,
        lastSeen: serverTimestamp(),
        syncState: "SYNCED",
        accessibilityHealthy: true,
      })
    );
    await assertFails(
      setDoc(doc(parentDb, `families/${FAMILY_ID}/status/current`), {
        consumedEpochDay: 0,
        lastSeen: serverTimestamp(),
        syncState: "SYNCED",
        accessibilityHealthy: true,
      })
    );
  });

  it("lets the parent read status; denies an unrelated user", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), `families/${FAMILY_ID}/status/current`), { consumedEpochDay: 0 });
    });
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertSucceeds(getDoc(doc(parentDb, `families/${FAMILY_ID}/status/current`)));
    await assertFails(getDoc(doc(otherDb, `families/${FAMILY_ID}/status/current`)));
  });

  it("lets the child write the app catalog; denies the parent", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertSucceeds(
      setDoc(doc(childDb, `families/${FAMILY_ID}/catalog/current`), {
        apps: [{ packageName: "com.instagram.android", label: "Instagram" }],
        updatedAt: serverTimestamp(),
      })
    );
    await assertFails(
      setDoc(doc(parentDb, `families/${FAMILY_ID}/catalog/current`), {
        apps: [],
        updatedAt: serverTimestamp(),
      })
    );
  });
});

describe("[hardening P0] parent unpair / account deletion is fully authorized", () => {
  async function seedFullFamily() {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const db = ctx.firestore();
      await setDoc(doc(db, `families/${FAMILY_ID}/config/current`), { enabled: true, configVersion: 3 });
      await setDoc(doc(db, `families/${FAMILY_ID}/config/current/apps/com.instagram.android`), { enabled: true });
      await setDoc(doc(db, `families/${FAMILY_ID}/status/current`), { consumedEpochDay: 1 });
      await setDoc(doc(db, `families/${FAMILY_ID}/catalog/current`), { apps: [] });
      await setDoc(doc(db, `families/${FAMILY_ID}/requests/r1`), { type: "TIME", status: "PENDING" });
    });
  }

  it("lets the parent delete every family document in PairingManager.unpair order", async () => {
    await seedFullFamily();
    const p = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertSucceeds(deleteDoc(doc(p, `families/${FAMILY_ID}/config/current/apps/com.instagram.android`)));
    await assertSucceeds(deleteDoc(doc(p, `families/${FAMILY_ID}/config/current`)));
    await assertSucceeds(deleteDoc(doc(p, `families/${FAMILY_ID}/status/current`)));
    await assertSucceeds(deleteDoc(doc(p, `families/${FAMILY_ID}/catalog/current`)));
    await assertSucceeds(deleteDoc(doc(p, `families/${FAMILY_ID}/requests/r1`)));
    await assertSucceeds(deleteDoc(doc(p, `families/${FAMILY_ID}`)));
  });

  it("deleting already-deleted subdocuments is idempotent for the parent (retry after interruption)", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const p = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertSucceeds(deleteDoc(doc(p, `families/${FAMILY_ID}/status/current`)));
    await assertSucceeds(deleteDoc(doc(p, `families/${FAMILY_ID}/catalog/current`)));
  });

  it("still denies the parent WRITING child-owned status/catalog (delete-only grant)", async () => {
    await seedFullFamily();
    const p = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertFails(updateDoc(doc(p, `families/${FAMILY_ID}/status/current`), { consumedEpochDay: 9 }));
    await assertFails(updateDoc(doc(p, `families/${FAMILY_ID}/catalog/current`), { apps: [] }));
  });

  it("denies an unrelated user deleting another family's status or catalog", async () => {
    await seedFullFamily();
    const o = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertFails(deleteDoc(doc(o, `families/${FAMILY_ID}/status/current`)));
    await assertFails(deleteDoc(doc(o, `families/${FAMILY_ID}/catalog/current`)));
  });

  it("after the family is deleted the child cannot recreate status/catalog via sync", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const p = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertSucceeds(deleteDoc(doc(p, `families/${FAMILY_ID}`)));
    const c = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertFails(setDoc(doc(c, `families/${FAMILY_ID}/status/current`), { consumedEpochDay: 1 }));
    await assertFails(setDoc(doc(c, `families/${FAMILY_ID}/catalog/current`), { apps: [] }));
  });
});

describe("[hardening] status history is bounded", () => {
  it("accepts ≤ 8 history days and rejects more", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const c = testEnv.authenticatedContext(CHILD_UID).firestore();
    const days = (n) => Object.fromEntries([...Array(n).keys()].map((i) => [String(20000 + i), { "a.b": 60 }]));
    await assertSucceeds(setDoc(doc(c, `families/${FAMILY_ID}/status/current`), { consumedEpochDay: 1, history: days(7) }));
    await assertFails(setDoc(doc(c, `families/${FAMILY_ID}/status/current`), { consumedEpochDay: 1, history: days(12) }));
  });
});

describe("[hardening] families/{familyId}/icons/{pkg} (bounded child icons)", () => {
  const { Bytes } = require("firebase/firestore");
  const small = () => Bytes.fromUint8Array(new Uint8Array(3000));
  const huge = () => Bytes.fromUint8Array(new Uint8Array(9000));
  const path = `families/${FAMILY_ID}/icons/com.instagram.android`;

  it("lets the child write a bounded icon; the parent can read it", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const c = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertSucceeds(setDoc(doc(c, path), { png: small(), fp: "0123456789abcdef", v: 1 }));
    const p = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertSucceeds(getDoc(doc(p, path)));
  });

  it("rejects oversized icons, extra fields and non-bytes payloads", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const c = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertFails(setDoc(doc(c, path), { png: huge(), fp: "x", v: 1 }));
    await assertFails(setDoc(doc(c, path), { png: small(), fp: "x", v: 1, extra: true }));
    await assertFails(setDoc(doc(c, path), { png: "not-bytes", fp: "x", v: 1 }));
  });

  it("denies the parent writing icons and an unrelated user reading them", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const p = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertFails(setDoc(doc(p, path), { png: small(), fp: "x", v: 1 }));
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), path), { png: small(), fp: "x", v: 1 });
    });
    const o = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertFails(getDoc(doc(o, path)));
    await assertSucceeds(deleteDoc(doc(p, path))); // unpair cleanup
  });
});

describe("families/{familyId}/requests/{requestId} (child asks, parent decides)", () => {
  it("lets the child create a PENDING TIME request", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertSucceeds(
      setDoc(doc(childDb, `families/${FAMILY_ID}/requests/req1`), {
        type: "TIME",
        packageName: "com.instagram.android",
        appName: "Instagram",
        minutes: 10,
        status: "PENDING",
        createdAt: serverTimestamp(),
      })
    );
  });

  it("lets the child create a PENDING UNPAIR request", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertSucceeds(
      setDoc(doc(childDb, `families/${FAMILY_ID}/requests/req1`), {
        type: "UNPAIR",
        status: "PENDING",
        createdAt: serverTimestamp(),
      })
    );
  });

  it("[fixed hole] denies the child self-forging an already-APPROVED request at creation", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertFails(
      setDoc(doc(childDb, `families/${FAMILY_ID}/requests/req1`), {
        type: "TIME",
        packageName: "com.instagram.android",
        appName: "Instagram",
        minutes: 10,
        status: "APPROVED",
        createdAt: serverTimestamp(),
      })
    );
  });

  it("denies the child creating a request with an unrecognized type", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertFails(
      setDoc(doc(childDb, `families/${FAMILY_ID}/requests/req1`), {
        type: "SOMETHING_ELSE",
        status: "PENDING",
        createdAt: serverTimestamp(),
      })
    );
  });

  it("denies the parent creating a request (child-only path)", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertFails(
      setDoc(doc(parentDb, `families/${FAMILY_ID}/requests/req1`), {
        type: "TIME",
        status: "PENDING",
        createdAt: serverTimestamp(),
      })
    );
  });

  async function seedRequest({ status = "PENDING", type = "TIME" } = {}) {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), `families/${FAMILY_ID}/requests/req1`), {
        type,
        status,
        createdAt: serverTimestamp(),
      });
    });
  }

  it("lets the parent update a request's status; denies the child", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    await seedRequest();
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertSucceeds(updateDoc(doc(parentDb, `families/${FAMILY_ID}/requests/req1`), { status: "APPROVED" }));
    await assertFails(updateDoc(doc(childDb, `families/${FAMILY_ID}/requests/req1`), { status: "APPROVED" }));
  });

  it("denies the child deleting their own still-PENDING request", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    await seedRequest({ status: "PENDING" });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertFails(deleteDoc(doc(childDb, `families/${FAMILY_ID}/requests/req1`)));
  });

  it("lets the child delete their own resolved (non-PENDING) request", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    await seedRequest({ status: "DENIED" });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertSucceeds(deleteDoc(doc(childDb, `families/${FAMILY_ID}/requests/req1`)));
  });

  it("lets the parent delete a request regardless of status", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    await seedRequest({ status: "PENDING" });
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    await assertSucceeds(deleteDoc(doc(parentDb, `families/${FAMILY_ID}/requests/req1`)));
  });
});

describe("unauthenticated access is denied everywhere", () => {
  it("denies unauthenticated reads/writes across every subtree", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    await seedConfig();
    const anonDb = testEnv.unauthenticatedContext().firestore();
    await assertFails(updateDoc(doc(anonDb, `families/${FAMILY_ID}/config/current`), { enabled: true }));
    await assertFails(setDoc(doc(anonDb, `families/${FAMILY_ID}/status/current`), { consumedEpochDay: 0 }));
    await assertFails(setDoc(doc(anonDb, `families/${FAMILY_ID}/catalog/current`), { apps: [] }));
    await assertFails(getDoc(doc(anonDb, `families/${FAMILY_ID}`)));
  });
});

// ── Core v5 additions (feature/sg-core) ─────────────────────────────────────────────────────

const { query, where, writeBatch } = require("firebase/firestore");

describe("[core v5] parent Family Hub list query", () => {
  it("lets a parent LIST exactly the families it owns (ParentalControlActivity.showFamilyHub query)", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID, familyId: "fam-a" });
    await seedFamily({ parentUid: OTHER_UID, childUid: "child-2", familyId: "fam-b" });
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    const snap = await assertSucceeds(
      getDocs(query(collection(parentDb, "families"), where("parentUid", "==", PARENT_UID)))
    );
    if (snap.size !== 1 || snap.docs[0].id !== "fam-a") throw new Error(`expected [fam-a], got ${snap.docs.map((d) => d.id)}`);
  });

  it("denies listing families without constraining to the caller's own parentUid", async () => {
    await seedFamily({ parentUid: PARENT_UID });
    const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertFails(getDocs(collection(otherDb, "families")));
    await assertFails(getDocs(query(collection(otherDb, "families"), where("parentUid", "==", PARENT_UID))));
  });
});

describe("[core v5] pairing claim must consume the family's current code atomically", () => {
  async function seedClaimable() {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      await setDoc(doc(ctx.firestore(), `families/${FAMILY_ID}`), {
        parentUid: null, childUid: CHILD_UID, childDeviceName: "Test Phone", currentPairingCode: CODE,
      });
    });
    await seedPairingCode();
  }

  it("allows the claim when pairing code + family bind happen in the same atomic write", async () => {
    await seedClaimable();
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    const batch = writeBatch(parentDb);
    batch.update(doc(parentDb, `pairing/${CODE}`), { consumed: true, parentUid: PARENT_UID });
    batch.update(doc(parentDb, `families/${FAMILY_ID}`), { parentUid: PARENT_UID });
    await assertSucceeds(batch.commit());
  });

  it("[fixed hole] denies binding parentUid on a family without claiming its pairing code", async () => {
    await seedClaimable();
    const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    await assertFails(updateDoc(doc(otherDb, `families/${FAMILY_ID}`), { parentUid: OTHER_UID }));
  });

  it("[fixed hole] denies the child pairing itself as its own parent", async () => {
    await seedClaimable();
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    const batch = writeBatch(childDb);
    batch.update(doc(childDb, `pairing/${CODE}`), { consumed: true, parentUid: CHILD_UID });
    batch.update(doc(childDb, `families/${FAMILY_ID}`), { parentUid: CHILD_UID });
    await assertFails(batch.commit());
  });
});

describe("[core v5] per-app policy document validation (parent-owned)", () => {
  const appPath = `families/${FAMILY_ID}/config/current/apps/com.google.android.youtube`;
  async function parentDb() {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    await seedConfig();
    return testEnv.authenticatedContext(PARENT_UID).firestore();
  }

  it("accepts a full v5 policy (daily cap + cycle + schedule + bonus)", async () => {
    const db = await parentDb();
    await assertSucceeds(setDoc(doc(db, appPath), {
      enabled: true, label: "YouTube", allowanceSeconds: 3600, dailyLimitEnabled: true, blockNow: false,
      cycleUsageSeconds: 600, cycleCooldownSeconds: 120,
      schedule: [{ days: [1, 2, 3, 4, 5], startMinute: 1260, endMinute: 420 }],
      bonusSeconds: 600, bonusEpochDay: 20422,
    }));
  });

  it("accepts null cycle/schedule (rule removed)", async () => {
    const db = await parentDb();
    await assertSucceeds(setDoc(doc(db, appPath), {
      enabled: true, label: "YouTube", allowanceSeconds: 3600, dailyLimitEnabled: false, blockNow: true,
      cycleUsageSeconds: null, cycleCooldownSeconds: null, schedule: null,
    }));
  });

  it("rejects out-of-range or mistyped values and unknown fields", async () => {
    const db = await parentDb();
    const base = { enabled: true, label: "YouTube", allowanceSeconds: 3600 };
    await assertFails(setDoc(doc(db, appPath), { ...base, allowanceSeconds: -5 }));
    await assertFails(setDoc(doc(db, appPath), { ...base, allowanceSeconds: 90000 }));
    await assertFails(setDoc(doc(db, appPath), { ...base, cycleUsageSeconds: 10, cycleCooldownSeconds: 120 }));
    await assertFails(setDoc(doc(db, appPath), { ...base, bonusSeconds: "lots" }));
    await assertFails(setDoc(doc(db, appPath), { ...base, schedule: "always" }));
    await assertFails(setDoc(doc(db, appPath), { ...base, isAdmin: true }));
  });
});

describe("[core v5] time request bounds", () => {
  it("denies a TIME request asking for an unbounded number of minutes", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    await assertFails(setDoc(doc(childDb, `families/${FAMILY_ID}/requests/big`), {
      type: "TIME", packageName: "com.instagram.android", appName: "Instagram",
      minutes: 100000, status: "PENDING", createdAt: serverTimestamp(),
    }));
  });
});

describe("[DEC22] deletion marker stops child writes during unpair", () => {
  it("lets only the parent set deletingAt, then denies every child write", async () => {
    await seedFamily({ parentUid: PARENT_UID, childUid: CHILD_UID });
    const childDb = testEnv.authenticatedContext(CHILD_UID).firestore();
    const parentDb = testEnv.authenticatedContext(PARENT_UID).firestore();
    const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
    const status = { consumedEpochDay: 0, lastSeen: serverTimestamp(), syncState: "SYNCED", accessibilityHealthy: true };

    // Before the marker the child writes normally.
    await assertSucceeds(setDoc(doc(childDb, `families/${FAMILY_ID}/status/current`), status));
    // Child and strangers cannot set the marker; the parent can, with the server time only.
    await assertFails(updateDoc(doc(childDb, `families/${FAMILY_ID}`), { deletingAt: serverTimestamp() }));
    await assertFails(updateDoc(doc(otherDb, `families/${FAMILY_ID}`), { deletingAt: serverTimestamp() }));
    await assertFails(updateDoc(doc(parentDb, `families/${FAMILY_ID}`), { deletingAt: Timestamp.fromMillis(1) }));
    await assertFails(updateDoc(doc(parentDb, `families/${FAMILY_ID}`), { deletingAt: serverTimestamp(), parentUid: OTHER_UID }));
    await assertSucceeds(updateDoc(doc(parentDb, `families/${FAMILY_ID}`), { deletingAt: serverTimestamp() }));

    // Every child write path is now denied ...
    await assertFails(setDoc(doc(childDb, `families/${FAMILY_ID}/status/current`), status));
    await assertFails(setDoc(doc(childDb, `families/${FAMILY_ID}/catalog/current`), { apps: [] }));
    await assertFails(setDoc(doc(childDb, `families/${FAMILY_ID}/icons/com.example`), { png: require("firebase/firestore").Bytes.fromUint8Array(new Uint8Array([1])), fp: "x", v: 1 }));
    await assertFails(setDoc(doc(childDb, `families/${FAMILY_ID}/requests/r1`), {
      type: "TIME", packageName: "com.example", appName: "Example", minutes: 5, status: "PENDING", createdAt: serverTimestamp() }));
    await assertFails(updateDoc(doc(childDb, `families/${FAMILY_ID}`), { childDeviceName: "New name" }));
    // ... while the parent's cleanup still works.
    await assertSucceeds(deleteDoc(doc(parentDb, `families/${FAMILY_ID}/status/current`)));
    await assertSucceeds(deleteDoc(doc(parentDb, `families/${FAMILY_ID}`)));
  });
});
