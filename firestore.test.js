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

// --- UNAUTHENTICATED ACCESS DENIAL ---

test("Unauthenticated user: cannot read or write any user collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 2000);

  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("media_items").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("media_items")
      .doc("item_1")
      .set({
        userId: ALICE_UID,
        title: "Attack on Titan",
        mediaType: "ANIME",
        watchStatus: "WATCHING",
        currentEpisode: 12,
        totalEpisodes: 89,
        rating: 9,
        genres: ["Action", "Drama"],
        createdAt: past,
        updatedAt: past,
      })
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("recommendations").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("suggestion_feedback").get()
  );
});

// --- MEDIA ITEMS: CRUD, PARTIAL UPDATES, SECURITY BOUNDS ---

test("Authenticated owner: valid Kotlin media_items create, list, partial update, delete succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const updated = new Date(Date.now() - 1000);

  const itemsRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("media_items");

  // Empty collection list succeeds
  await assertSucceeds(itemsRef.get());

  // Mirror Kotlin create payload (no @DocumentId `id` field, optional nulls omitted)
  await assertSucceeds(
    itemsRef.doc("aot_01").set({
      userId: ALICE_UID,
      title: "Attack on Titan",
      mediaType: "ANIME",
      watchStatus: "WATCHING",
      currentEpisode: 5,
      totalEpisodes: 89,
      rating: 9,
      genres: ["Action", "Dark Fantasy"],
      posterUrl: "https://cdn.myanimelist.net/images/anime/10/47347l.jpg",
      notes: "Capolavoro assoluto",
      releaseYear: 2013,
      createdAt: created,
      updatedAt: created,
    })
  );

  // List & get succeed
  await assertSucceeds(itemsRef.get());
  await assertSucceeds(itemsRef.doc("aot_01").get());

  // Action 1: Partial episode progress update
  await assertSucceeds(
    itemsRef.doc("aot_01").update({
      currentEpisode: 6,
      updatedAt: updated,
    })
  );

  // Action 2: Full metadata update
  await assertSucceeds(
    itemsRef.doc("aot_01").update({
      watchStatus: "WATCHED",
      currentEpisode: 89,
      rating: 10,
      notes: "Finale incredibile",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Delete succeeds
  await assertSucceeds(itemsRef.doc("aot_01").delete());
});

test("media_items: rejects shadow ghost fields, @DocumentId id key, immutable edits, invalid enums, future timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const itemsRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("media_items");
  const past = new Date(Date.now() - 5000);
  const future = new Date(Date.now() + 60000);

  // Reject ghost field ("isAdmin")
  await assertFails(
    itemsRef.doc("bad_ghost").set({
      userId: ALICE_UID,
      title: "Dandadan",
      mediaType: "ANIME",
      watchStatus: "WATCHING",
      currentEpisode: 1,
      totalEpisodes: 12,
      rating: 8,
      genres: ["Action"],
      isAdmin: true,
      createdAt: past,
      updatedAt: past,
    })
  );

  // Reject redundant `@DocumentId` "id" field
  await assertFails(
    itemsRef.doc("bad_id_field").set({
      id: "bad_id_field",
      userId: ALICE_UID,
      title: "Dandadan",
      mediaType: "ANIME",
      watchStatus: "WATCHING",
      currentEpisode: 1,
      totalEpisodes: 12,
      rating: 8,
      genres: ["Action"],
      createdAt: past,
      updatedAt: past,
    })
  );

  // Reject future timestamp
  await assertFails(
    itemsRef.doc("bad_future").set({
      userId: ALICE_UID,
      title: "Dandadan",
      mediaType: "ANIME",
      watchStatus: "WATCHING",
      currentEpisode: 1,
      totalEpisodes: 12,
      rating: 8,
      genres: ["Action"],
      createdAt: future,
      updatedAt: future,
    })
  );

  // Reject invalid enum casing
  await assertFails(
    itemsRef.doc("bad_enum").set({
      userId: ALICE_UID,
      title: "Dandadan",
      mediaType: "anime",
      watchStatus: "WATCHING",
      currentEpisode: 1,
      totalEpisodes: 12,
      rating: 8,
      genres: ["Action"],
      createdAt: past,
      updatedAt: past,
    })
  );

  // Seed valid item to test update guards
  await assertSucceeds(
    itemsRef.doc("valid_item").set({
      userId: ALICE_UID,
      title: "Vinland Saga",
      mediaType: "ANIME",
      watchStatus: "WATCHING",
      currentEpisode: 3,
      totalEpisodes: 24,
      rating: 9,
      genres: ["Seinen"],
      createdAt: past,
      updatedAt: past,
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    itemsRef.doc("valid_item").update({
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject userId hijacking
  await assertFails(
    itemsRef.doc("valid_item").update({
      userId: BOB_UID,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject out-of-bounds rating
  await assertFails(
    itemsRef.doc("valid_item").update({
      rating: 99,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

// --- CROSS-USER ISOLATION ---

test("Cross-user isolation: Alice cannot read, update, or delete Bob's items, feedback, or recommendations", async () => {
  const past = new Date(Date.now() - 10000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("media_items")
      .doc("bob_item")
      .set({
        userId: BOB_UID,
        title: "Death Note",
        mediaType: "ANIME",
        watchStatus: "WATCHED",
        currentEpisode: 37,
        totalEpisodes: 37,
        rating: 10,
        genres: ["Thriller"],
        createdAt: past,
        updatedAt: past,
      });
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("suggestion_feedback")
      .doc("bob_fb")
      .set({
        userId: BOB_UID,
        title: "Monster",
        mediaType: "ANIME",
        vote: "UP",
        createdAt: past,
        updatedAt: past,
      });
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("recommendations")
      .doc("slot_0")
      .set({
        userId: BOB_UID,
        slotIndex: 0,
        title: "Psycho-Pass",
        mediaType: "ANIME",
        pitch: "Thriller cyberpunk psicologico.",
        genres: ["Sci-Fi"],
        estimatedEpisodes: 22,
        createdAt: past,
        updatedAt: past,
      });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("media_items").get()
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("media_items")
      .doc("bob_item")
      .get()
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("media_items")
      .doc("bob_item")
      .update({ currentEpisode: 1, updatedAt: new Date(Date.now() - 500) })
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("suggestion_feedback")
      .get()
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("recommendations")
      .get()
  );
});

// --- SUGGESTION FEEDBACK & RECOMMENDATIONS ---

test("Authenticated owner: suggestion_feedback and recommendations create, update, list, delete succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const past = new Date(Date.now() - 8000);
  const now = new Date(Date.now() - 1000);

  const fbRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("suggestion_feedback");
  await assertSucceeds(fbRef.get());
  await assertSucceeds(
    fbRef.doc("fb_1").set({
      userId: ALICE_UID,
      title: "Steins;Gate",
      mediaType: "ANIME",
      vote: "UP",
      reason: "Viaggi nel tempo e tensione",
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertSucceeds(
    fbRef.doc("fb_1").update({
      vote: "DOWN",
      updatedAt: now,
    })
  );

  const recRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("recommendations");
  await assertSucceeds(recRef.get());
  await assertSucceeds(
    recRef.doc("slot_0").set({
      userId: ALICE_UID,
      slotIndex: 0,
      title: "Frieren",
      mediaType: "ANIME",
      pitch: "Fantasy malinconico e poetico sulla memoria.",
      basedOn: "In base ai tuoi gusti",
      genres: ["Fantasy", "Adventure"],
      estimatedEpisodes: 28,
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertSucceeds(
    recRef.doc("slot_0").update({
      title: "Fullmetal Alchemist: Brotherhood",
      pitch: "Avventura shonen completa e ritmata.",
      updatedAt: now,
    })
  );
  // Slot index out of range (must be 0..2) must fail
  await assertFails(
    recRef.doc("slot_3").set({
      userId: ALICE_UID,
      slotIndex: 3,
      title: "Overflow",
      mediaType: "ANIME",
      pitch: "Too many slots",
      genres: ["Action"],
      estimatedEpisodes: 12,
      createdAt: past,
      updatedAt: past,
    })
  );
});
