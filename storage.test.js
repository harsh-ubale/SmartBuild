const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-smartbuild-storage";
const SUPPLIER_UID = "sup_dave";
const OTHER_SUPPLIER_UID = "sup_other";
const CUSTOMER_UID = "cust_alice";

const [storageHost, storagePortStr] = (
  process.env.FIREBASE_STORAGE_EMULATOR_HOST || "127.0.0.1:9199"
).split(":");
const storagePort = parseInt(storagePortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./storage.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    storage: {
      rules,
      host: storageHost,
      port: storagePort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

test("Material image Storage rules: owner upload (<=5MB image), customer read-only, cross-user & invalid type/size denied", async () => {
  const supStorage = testEnv.authenticatedContext(SUPPLIER_UID).storage();
  const otherStorage = testEnv.authenticatedContext(OTHER_SUPPLIER_UID).storage();
  const custStorage = testEnv.authenticatedContext(CUSTOMER_UID).storage();
  const unauthStorage = testEnv.unauthenticatedContext().storage();

  const validJpegBytes = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10]);
  const matPath = `materials/${SUPPLIER_UID}/mat_101/product_1.jpg`;

  // Unauthenticated upload and read are denied
  await assertFails(
    unauthStorage.ref(matPath).put(validJpegBytes, { contentType: "image/jpeg" })
  );
  await assertFails(unauthStorage.ref(matPath).getDownloadURL());

  // Supplier uploads valid JPG under own UID & material ID
  await assertSucceeds(
    supStorage.ref(matPath).put(validJpegBytes, { contentType: "image/jpeg" })
  );

  // Authenticated customer can read/download published product photo
  await assertSucceeds(custStorage.ref(matPath).getDownloadURL());

  // Customer and other supplier CANNOT overwrite or delete supplier's image
  await assertFails(
    custStorage.ref(matPath).put(validJpegBytes, { contentType: "image/jpeg" })
  );
  await assertFails(
    otherStorage.ref(matPath).put(validJpegBytes, { contentType: "image/jpeg" })
  );
  await assertFails(custStorage.ref(matPath).delete());
  await assertFails(otherStorage.ref(matPath).delete());

  // Disallow non-image MIME type (e.g., text/plain or application/pdf)
  await assertFails(
    supStorage
      .ref(`materials/${SUPPLIER_UID}/mat_101/bad.txt`)
      .put(new Uint8Array([0x41, 0x42]), { contentType: "text/plain" })
  );

  // Disallow oversized image > 5 MB
  const oversized = new Uint8Array(5 * 1024 * 1024 + 64);
  await assertFails(
    supStorage
      .ref(`materials/${SUPPLIER_UID}/mat_101/too_big.jpg`)
      .put(oversized, { contentType: "image/jpeg" })
  );

  // Disallow writing outside allowed prefixes
  await assertFails(
    supStorage
      .ref(`public/random.jpg`)
      .put(validJpegBytes, { contentType: "image/jpeg" })
  );

  // Supplier CAN delete own replaced/removed material photo
  await assertSucceeds(supStorage.ref(matPath).delete());
});
