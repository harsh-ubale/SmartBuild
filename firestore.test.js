const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_harsh";
const ADMIN_EMAIL = "ubaleharsh21@gmail.com";
const CUSTOMER_UID = "cust_alice";
const DESIGNER_UID = "des_bob";
const CONTRACTOR_UID = "con_charlie";
const SUPPLIER_UID = "sup_dave";
const OTHER_UID = "other_eve";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(msOffset = 2000) {
  return new Date(Date.now() - msOffset);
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

test("Unauthenticated users are denied across all collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(CUSTOMER_UID).get());
  await assertFails(unauthDb.collection("providers").where("verified", "==", true).get());
  await assertFails(unauthDb.collection("materials").where("available", "==", true).get());
  await assertFails(unauthDb.collection("projects").where("participantUids", "array-contains", CUSTOMER_UID).get());
});

test("Email spoofing: unverified admin email cannot list users or approve access", async () => {
  const spoofDb = testEnv.authenticatedContext("spoof_uid", {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();

  await assertFails(spoofDb.collection("users").get());
  await assertFails(
    spoofDb.collection("users").doc("spoof_uid").set({
      uid: "spoof_uid",
      fullName: "Spoofer",
      email: ADMIN_EMAIL,
      role: "ADMIN",
      accessStatus: "APPROVED",
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );
});

test("Customers get immediate APPROVED access while business portals enforce PENDING status and block self-approval", async () => {
  const custDb = testEnv.authenticatedContext(CUSTOMER_UID, {
    email: "alice@example.com",
    email_verified: true,
  }).firestore();

  // Valid immediate APPROVED registration for Customer
  await assertSucceeds(
    custDb.collection("users").doc(CUSTOMER_UID).set({
      uid: CUSTOMER_UID,
      fullName: "Alice Homeowner",
      email: "alice@example.com",
      phone: "+919876543210",
      address: "Pune, MH",
      role: "CUSTOMER",
      accessStatus: "APPROVED",
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );

  // Reject Customer escalating role to ADMIN
  await assertFails(
    custDb.collection("users").doc(CUSTOMER_UID).update({
      role: "ADMIN",
      updatedAt: pastDate(500),
    })
  );

  // Reject Ghost field update
  await assertFails(
    custDb.collection("users").doc(CUSTOMER_UID).update({
      isVerified: true,
      updatedAt: pastDate(500),
    })
  );

  // Business portal (DESIGNER) cannot self-approve on creation or register without valid GSTIN
  const desDb = testEnv.authenticatedContext(DESIGNER_UID, {
    email: "bob@example.com",
    email_verified: true,
  }).firestore();

  await assertFails(
    desDb.collection("users").doc(DESIGNER_UID).set({
      uid: DESIGNER_UID,
      fullName: "Bob Architect",
      email: "bob@example.com",
      role: "DESIGNER",
      accessStatus: "APPROVED",
      gstin: "27AABCU9603R1ZM",
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );

  // Business portal (DESIGNER) succeeds with PENDING and valid GSTIN, and cannot self-approve later
  await assertSucceeds(
    desDb.collection("users").doc(DESIGNER_UID).set({
      uid: DESIGNER_UID,
      fullName: "Bob Architect",
      email: "bob@example.com",
      role: "DESIGNER",
      accessStatus: "PENDING",
      businessName: "Bob Spatial Studio",
      gstin: "27AABCU9603R1ZM",
      businessEmail: "bob@studio.in",
      businessAddress: "Pune, MH",
      mobileVerified: false,
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );

  await assertFails(
    desDb.collection("users").doc(DESIGNER_UID).update({
      accessStatus: "APPROVED",
      updatedAt: pastDate(500),
    })
  );

  // Unique GSTIN reservation succeeds for Designer and prevents duplicate claim by another user
  await assertSucceeds(
    desDb.collection("gstin_registry").doc("27AABCU9603R1ZM").set({
      gstin: "27AABCU9603R1ZM",
      ownerUid: DESIGNER_UID,
      businessName: "Bob Spatial Studio",
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );

  const otherDb = testEnv.authenticatedContext(OTHER_UID, {
    email: "eve@example.com",
    email_verified: true,
  }).firestore();

  await assertFails(
    otherDb.collection("gstin_registry").doc("27AABCU9603R1ZM").set({
      gstin: "27AABCU9603R1ZM",
      ownerUid: OTHER_UID,
      businessName: "Duplicate Claim Co",
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );

  // Pre-upload check on deterministic docId and missing provider doc must succeed (not error on resource == null)
  await assertSucceeds(desDb.collection("business_documents").doc(`${DESIGNER_UID}_GST_CERTIFICATE`).get());
  await assertSucceeds(desDb.collection("providers").doc(DESIGNER_UID).get());

  // Business document upload & cross-user isolation
  await assertSucceeds(
    desDb.collection("business_documents").doc(`${DESIGNER_UID}_GST_CERTIFICATE`).set({
      ownerUid: DESIGNER_UID,
      docType: "GST_CERTIFICATE",
      label: "GST Registration Certificate",
      fileName: "gst_reg06.pdf",
      mimeType: "application/pdf",
      fileSizeBytes: 12400,
      contentBase64: "JVBERi0xLjQK",
      verificationStatus: "SUBMITTED",
      adminRemarks: "",
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );
  await assertFails(otherDb.collection("business_documents").doc(`${DESIGNER_UID}_GST_CERTIFICATE`).get());
  await assertFails(otherDb.collection("business_documents").get());

  // Admin can list & inspect all uploaded business documents and verify or flag them
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  await assertSucceeds(adminDb.collection("business_documents").get());
  await assertSucceeds(
    adminDb.collection("business_documents").doc(`${DESIGNER_UID}_GST_CERTIFICATE`).update({
      verificationStatus: "VERIFIED",
      adminRemarks: "GSTIN matches certificate",
      updatedAt: pastDate(200),
    })
  );

  // Reject PII cross-user read on users
  await assertFails(otherDb.collection("users").doc(CUSTOMER_UID).get());
});

test("Admin ACTION_REQUIRED request allows business document update and resubmission", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(CONTRACTOR_UID).set({
      uid: CONTRACTOR_UID,
      fullName: "Charlie Builder",
      email: "charlie@example.com",
      role: "CONTRACTOR",
      accessStatus: "PENDING",
      businessName: "Charlie Infra Pvt Ltd",
      gstin: "29AABCU9603R1ZJ",
      createdAt: pastDate(5000),
      updatedAt: pastDate(5000),
    });
  });

  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();
  const conDb = testEnv.authenticatedContext(CONTRACTOR_UID, {
    email: "charlie@example.com",
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    adminDb.collection("users").doc(CONTRACTOR_UID).update({
      accessStatus: "ACTION_REQUIRED",
      rejectionReason: "Clearer Business License required",
      adminNote: "Please re-upload Business License PDF",
      updatedAt: pastDate(1000),
    })
  );

  // Contractor resubmits with PENDING (cannot skip directly to APPROVED)
  await assertFails(
    conDb.collection("users").doc(CONTRACTOR_UID).update({
      accessStatus: "APPROVED",
      updatedAt: pastDate(500),
    })
  );

  await assertSucceeds(
    conDb.collection("users").doc(CONTRACTOR_UID).update({
      accessStatus: "PENDING",
      gstin: "29AABCU9603R1ZJ",
      rejectionReason: "",
      updatedAt: pastDate(500),
    })
  );
});

test("Verified Admin can approve users, create verified providers, and manage support tickets", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(CUSTOMER_UID).set({
      uid: CUSTOMER_UID,
      fullName: "Alice",
      email: "alice@example.com",
      role: "CUSTOMER",
      accessStatus: "PENDING",
      createdAt: pastDate(5000),
      updatedAt: pastDate(5000),
    });
  });

  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  await assertSucceeds(adminDb.collection("users").get());
  await assertSucceeds(
    adminDb.collection("users").doc(CUSTOMER_UID).update({
      accessStatus: "APPROVED",
      adminNote: "Verified homeowner",
      updatedAt: pastDate(500),
    })
  );

  // Admin cannot change a Customer's fixed role to Designer or any other role
  await assertFails(
    adminDb.collection("users").doc(CUSTOMER_UID).update({
      role: "DESIGNER",
      updatedAt: pastDate(400),
    })
  );

  // Seed a Designer account and verify Admin cannot change Designer into Customer
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(DESIGNER_UID).set({
      uid: DESIGNER_UID,
      fullName: "Bob Architect",
      email: "bob@example.com",
      role: "DESIGNER",
      accessStatus: "PENDING",
      createdAt: pastDate(5000),
      updatedAt: pastDate(5000),
    });
  });

  await assertFails(
    adminDb.collection("users").doc(DESIGNER_UID).update({
      role: "CUSTOMER",
      updatedAt: pastDate(300),
    })
  );

  await assertSucceeds(
    adminDb.collection("users").doc(DESIGNER_UID).update({
      accessStatus: "APPROVED",
      role: "CONTRACTOR",
      adminNote: "Approved as Civil Contractor",
      updatedAt: pastDate(200),
    })
  );

  await assertSucceeds(
    adminDb.collection("providers").doc(DESIGNER_UID).set({
      ownerUid: DESIGNER_UID,
      providerType: "DESIGNER",
      name: "Apex Spatial Studio",
      location: "Bengaluru",
      specialization: "Modern Villas",
      services: ["Floor Plans", "3D Elevations"],
      experienceYears: 9,
      startingPrice: 45000,
      rating: 4.8,
      reviewCount: 24,
      completedProjects: 18,
      bio: "Sustainable architectural studio",
      verified: true,
      createdAt: pastDate(1000),
      updatedAt: pastDate(1000),
    })
  );
});

test("Approved Customer & Designer full workflow: project, request, quotation, payment, design doc", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(CUSTOMER_UID).set({
      uid: CUSTOMER_UID,
      fullName: "Alice",
      email: "alice@example.com",
      role: "CUSTOMER",
      accessStatus: "APPROVED",
      createdAt: pastDate(10000),
      updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(DESIGNER_UID).set({
      uid: DESIGNER_UID,
      fullName: "Bob Architect",
      email: "bob@example.com",
      role: "DESIGNER",
      accessStatus: "APPROVED",
      createdAt: pastDate(10000),
      updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(SUPPLIER_UID).set({
      uid: SUPPLIER_UID,
      fullName: "Dave Supplies",
      email: "dave@example.com",
      role: "SUPPLIER",
      accessStatus: "APPROVED",
      createdAt: pastDate(10000),
      updatedAt: pastDate(10000),
    });
  });

  const custDb = testEnv.authenticatedContext(CUSTOMER_UID).firestore();
  const desDb = testEnv.authenticatedContext(DESIGNER_UID).firestore();
  const supDb = testEnv.authenticatedContext(SUPPLIER_UID).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();

  // Customer creates project (no "id" key; server timestamps)
  await assertSucceeds(
    custDb.collection("projects").doc("proj_1").set({
      customerUid: CUSTOMER_UID,
      customerName: "Alice",
      name: "Dream Villa",
      location: "Pune",
      plotArea: 2400,
      areaUnit: "SQ_FT",
      propertyType: "VILLA",
      floors: 2,
      budget: 7500000,
      preferredStyle: "Contemporary",
      expectedStartDate: "2027-01-15",
      additionalRequirements: "Solar ready roof",
      status: "PLANNING",
      progressPercent: 10,
      participantUids: [CUSTOMER_UID],
      createdAt: pastDate(5000),
      updatedAt: pastDate(5000),
    })
  );

  // Reject future timestamp
  await assertFails(
    custDb.collection("projects").doc("proj_future").set({
      customerUid: CUSTOMER_UID,
      customerName: "Alice",
      name: "Future Villa",
      location: "Pune",
      plotArea: 2400,
      areaUnit: "SQ_FT",
      propertyType: "VILLA",
      floors: 2,
      budget: 5000000,
      status: "PLANNING",
      progressPercent: 0,
      participantUids: [CUSTOMER_UID],
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Filtered project query succeeds; unfiltered query fails
  await assertSucceeds(custDb.collection("projects").where("participantUids", "array-contains", CUSTOMER_UID).get());
  await assertFails(custDb.collection("projects").get());

  // Other user cannot read Alice's project
  await assertFails(otherDb.collection("projects").doc("proj_1").get());

  // Customer sends Service Request to Designer
  await assertSucceeds(
    custDb.collection("service_requests").doc("req_1").set({
      customerUid: CUSTOMER_UID,
      customerName: "Alice",
      providerUid: DESIGNER_UID,
      providerName: "Bob Architect",
      providerType: "DESIGNER",
      projectId: "proj_1",
      projectName: "Dream Villa",
      requirements: "Need 2D floor plan and 3D facade",
      status: "PENDING",
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(4000),
      updatedAt: pastDate(4000),
    })
  );

  // Designer creates Quotation
  await assertSucceeds(
    desDb.collection("quotations").doc("quote_1").set({
      requestId: "req_1",
      projectId: "proj_1",
      projectName: "Dream Villa",
      customerUid: CUSTOMER_UID,
      customerName: "Alice",
      providerUid: DESIGNER_UID,
      providerName: "Bob Architect",
      providerType: "DESIGNER",
      quotedPrice: 85000,
      description: "Complete architectural drawings & 3D renders",
      validityDate: "2026-12-30",
      paymentTerms: "50% advance",
      status: "PENDING",
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(3000),
      updatedAt: pastDate(3000),
    })
  );

  // Customer accepts quotation and assigns designer to project
  await assertSucceeds(
    custDb.collection("quotations").doc("quote_1").update({
      status: "ACCEPTED",
      updatedAt: pastDate(2000),
    })
  );

  await assertSucceeds(
    custDb.collection("projects").doc("proj_1").update({
      selectedDesignerUid: DESIGNER_UID,
      selectedDesignerName: "Bob Architect",
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      status: "DESIGN_IN_PROGRESS",
      updatedAt: pastDate(2000),
    })
  );

  // Designer submits view-only design document
  await assertSucceeds(
    desDb.collection("projects").doc("proj_1").collection("designs").doc("des_v1").set({
      projectId: "proj_1",
      title: "Ground & First Floor Plan",
      versionLabel: "v1.0",
      notes: "South-facing courtyard layout",
      designerUid: DESIGNER_UID,
      designerName: "Bob Architect",
      customerUid: CUSTOMER_UID,
      status: "SUBMITTED",
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(1500),
      updatedAt: pastDate(1500),
    })
  );

  // Customer approves design
  await assertSucceeds(
    custDb.collection("projects").doc("proj_1").collection("designs").doc("des_v1").update({
      status: "APPROVED",
      customerFeedback: "Approved for structural detailing",
      updatedAt: pastDate(1000),
    })
  );

  // Missing-doc pre-reads succeed cleanly for signed-in users instead of PERMISSION_DENIED
  await assertSucceeds(custDb.collection("providers").doc("missing_provider_id").get());
  await assertSucceeds(custDb.collection("payments").doc("missing_payment_id").get());
  await assertSucceeds(custDb.collection("material_orders").doc("missing_order_id").get());

  // Customer CANNOT forge signatureVerified: true or underpay quotation; valid direct payment succeeds
  await assertFails(
    custDb.collection("payments").doc("pay_1_forged_sig").set({
      customerUid: CUSTOMER_UID,
      customerName: "Alice",
      providerUid: DESIGNER_UID,
      providerName: "Bob Architect",
      projectId: "proj_1",
      quotationId: "quote_1",
      description: "Design fee milestone",
      amount: 85000,
      paymentMethod: "RAZORPAY_UPI",
      orderId: "order_rzp_1001",
      transactionRef: "pay_rzp_99881",
      signatureVerified: true,
      status: "SUCCESS",
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(500),
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    custDb.collection("payments").doc("pay_1_underpaid").set({
      customerUid: CUSTOMER_UID,
      customerName: "Alice",
      providerUid: DESIGNER_UID,
      providerName: "Bob Architect",
      projectId: "proj_1",
      quotationId: "quote_1",
      description: "Underpaid design fee",
      amount: 100,
      paymentMethod: "RAZORPAY_TEST",
      orderId: "pay_1_underpaid",
      transactionRef: "rzp_underpaid",
      signatureVerified: false,
      status: "SUCCESS",
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(500),
      updatedAt: pastDate(500),
    })
  );

  // Customer can record a FAILED payment attempt, AND complete direct valid quotation payment with signatureVerified: false
  await assertSucceeds(
    custDb.collection("payments").doc("pay_1_fail").set({
      customerUid: CUSTOMER_UID,
      customerName: "Alice",
      providerUid: DESIGNER_UID,
      providerName: "Bob Architect",
      projectId: "proj_1",
      quotationId: "quote_1",
      description: "Design fee milestone",
      amount: 85000,
      paymentMethod: "RAZORPAY_TEST_CHECKOUT",
      orderId: "pay_1_fail",
      transactionRef: "rzp_failed_1",
      signatureVerified: false,
      status: "FAILED",
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(500),
      updatedAt: pastDate(500),
    })
  );

  const custQuoteBatch = custDb.batch();
  custQuoteBatch.set(custDb.collection("payments").doc("pay_1_direct"), {
    customerUid: CUSTOMER_UID,
    customerName: "Alice",
    providerUid: DESIGNER_UID,
    providerName: "Bob Architect",
    projectId: "proj_1",
    quotationId: "quote_1",
    description: "Design fee milestone",
    amount: 85000,
    paymentMethod: "RAZORPAY_TEST",
    orderId: "pay_1_direct",
    transactionRef: "rzp_test_99881",
    signatureVerified: false,
    verificationSource: "IN_APP_RAZORPAY_TEST",
    paymentMode: "RAZORPAY",
    paymentStatus: "SUCCESS",
    status: "SUCCESS",
    participantUids: [CUSTOMER_UID, DESIGNER_UID],
    createdAt: pastDate(500),
    updatedAt: pastDate(500),
  });
  custQuoteBatch.update(custDb.collection("quotations").doc("quote_1"), {
    status: "PAID",
    paidAmount: 85000,
    paidInstallmentsCount: 0,
    paymentMode: "RAZORPAY",
    paymentStatus: "SUCCESS",
    updatedAt: pastDate(500),
  });
  await assertSucceeds(custQuoteBatch.commit());

  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    adminDb.collection("payments").doc("pay_1").set({
      customerUid: CUSTOMER_UID,
      customerName: "Alice",
      providerUid: DESIGNER_UID,
      providerName: "Bob Architect",
      projectId: "proj_1",
      quotationId: "quote_1",
      description: "Design fee milestone",
      amount: 85000,
      paymentMethod: "RAZORPAY_TEST_CHECKOUT",
      orderId: "pay_1",
      transactionRef: "pay_rzp_99881",
      signatureVerified: true,
      verificationSource: "BACKEND_HMAC_AND_API",
      status: "SUCCESS",
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(500),
      updatedAt: pastDate(500),
    })
  );

  // Supplier creates material item
  await assertSucceeds(
    supDb.collection("materials").doc("mat_1").set({
      supplierUid: SUPPLIER_UID,
      supplierName: "Dave Supplies",
      supplierLocation: "Pune",
      category: "CEMENT",
      productName: "UltraTech OPC 53 Grade",
      price: 410,
      unit: "per 50kg bag",
      available: true,
      specifications: "IS 12269 certified",
      createdAt: pastDate(500),
      updatedAt: pastDate(500),
    })
  );
});

test("Customer-only project creation: approved businesses and admin are denied creating projects", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(DESIGNER_UID).set({
      uid: DESIGNER_UID,
      fullName: "Bob Architect",
      email: "bob@example.com",
      role: "DESIGNER",
      accessStatus: "APPROVED",
      createdAt: pastDate(10000),
      updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(CONTRACTOR_UID).set({
      uid: CONTRACTOR_UID,
      fullName: "Charlie Builder",
      email: "charlie@example.com",
      role: "CONTRACTOR",
      accessStatus: "APPROVED",
      createdAt: pastDate(10000),
      updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(SUPPLIER_UID).set({
      uid: SUPPLIER_UID,
      fullName: "Dave Supplies",
      email: "dave@example.com",
      role: "SUPPLIER",
      accessStatus: "APPROVED",
      createdAt: pastDate(10000),
      updatedAt: pastDate(10000),
    });
  });

  const desDb = testEnv.authenticatedContext(DESIGNER_UID).firestore();
  const conDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const supDb = testEnv.authenticatedContext(SUPPLIER_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  const buildPayload = (uid, name) => ({
    customerUid: uid,
    customerName: name,
    name: "Unauthorized Business Project",
    location: "Pune",
    plotArea: 2000,
    areaUnit: "SQ_FT",
    propertyType: "VILLA",
    floors: 2,
    budget: 5000000,
    status: "PLANNING",
    progressPercent: 0,
    participantUids: [uid],
    createdAt: pastDate(1000),
    updatedAt: pastDate(1000),
  });

  await assertFails(desDb.collection("projects").doc("proj_des").set(buildPayload(DESIGNER_UID, "Bob Architect")));
  await assertFails(conDb.collection("projects").doc("proj_con").set(buildPayload(CONTRACTOR_UID, "Charlie Builder")));
  await assertFails(supDb.collection("projects").doc("proj_sup").set(buildPayload(SUPPLIER_UID, "Dave Supplies")));
  await assertFails(adminDb.collection("projects").doc("proj_adm").set(buildPayload(ADMIN_UID, "Admin")));
});

test("All-India & special GSTIN formats are accepted in user registration", async () => {
  const cases = [
    ["gst_delhi", "07AAACR5055K1Z7", "DESIGNER"],
    ["gst_jk", "01AAACR5055K1Z1", "CONTRACTOR"],
    ["gst_ladakh", "38AAACR5055K1Z4", "SUPPLIER"],
    ["gst_ap", "37AAACR5055K1Z6", "SUPPLIER"],
    ["gst_tds_tan", "27MUMD12345A1D0", "CONTRACTOR"],
    ["gst_uin", "0718UNP00123UZ2", "DESIGNER"],
    ["gst_oidar", "9618OID00123OC5", "SUPPLIER"]
  ];
  for (const [uid, gstin, role] of cases) {
    const db = testEnv.authenticatedContext(uid, {
      email: `${uid}@example.com`,
      email_verified: true,
    }).firestore();
    await assertSucceeds(
      db.collection("users").doc(uid).set({
        uid,
        fullName: `Biz ${uid}`,
        email: `${uid}@example.com`,
        role,
        accessStatus: "PENDING",
        businessName: `Company ${uid}`,
        gstin,
        createdAt: pastDate(),
        updatedAt: pastDate(),
      })
    );
  }
});

test("Direct material order requires atomic verified payment, prevents unpaid/tampered orders, and restricts status tracking to Supplier & Admin", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(CUSTOMER_UID).set({
      uid: CUSTOMER_UID,
      fullName: "Alice Homeowner",
      email: "alice@example.com",
      role: "CUSTOMER",
      accessStatus: "APPROVED",
      createdAt: pastDate(10000),
      updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(SUPPLIER_UID).set({
      uid: SUPPLIER_UID,
      fullName: "Dave Supplies",
      email: "dave@example.com",
      role: "SUPPLIER",
      accessStatus: "APPROVED",
      createdAt: pastDate(10000),
      updatedAt: pastDate(10000),
    });
    await db.collection("materials").doc("mat_cement").set({
      supplierUid: SUPPLIER_UID,
      supplierName: "Dave Supplies",
      supplierLocation: "Pune",
      category: "CEMENT",
      productName: "UltraTech OPC 53",
      price: 400,
      unit: "per bag",
      stockQuantity: 50,
      available: true,
      specifications: "IS 12269",
      createdAt: pastDate(10000),
      updatedAt: pastDate(10000),
    });
  });

  const custDb = testEnv.authenticatedContext(CUSTOMER_UID).firestore();
  const supDb = testEnv.authenticatedContext(SUPPLIER_UID).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  const orderId = "ord_mat_1001";
  const orderPayload = {
    orderNumber: "SB-ORD-1001",
    customerUid: CUSTOMER_UID,
    customerName: "Alice Homeowner",
    supplierUid: SUPPLIER_UID,
    supplierName: "Dave Supplies",
    projectId: "",
    projectName: "",
    deliveryAddress: "Baner Road, Pune",
    notes: "Unload near main gate",
    items: [
      {
        materialId: "mat_cement",
        productName: "UltraTech OPC 53",
        category: "CEMENT",
        unit: "per bag",
        unitPrice: 400,
        quantity: 10,
        lineTotal: 4000,
      },
    ],
    subtotal: 4000,
    gstAmount: 720,
    totalAmount: 4720,
    paymentId: orderId,
    transactionRef: "rzp_qr_889911",
    paymentStatus: "SUCCESS",
    orderStatus: "PAYMENT_CONFIRMED",
    estimatedDeliveryDate: "",
    deliveryPartner: "",
    trackingId: "",
    dispatchRemarks: "",
    statusHistory: [
      {
        status: "PAYMENT_CONFIRMED",
        title: "Payment Confirmed",
        remarks: "Verified via Razorpay QR",
        updatedByUid: CUSTOMER_UID,
        updatedByName: "Alice Homeowner",
        timestampEpochMs: Date.now() - 2000,
      },
    ],
    participantUids: [CUSTOMER_UID, SUPPLIER_UID],
    createdAt: pastDate(500),
    updatedAt: pastDate(500),
  };

  // Unpaid order without atomic payment document is DENIED
  await assertFails(custDb.collection("material_orders").doc(orderId).set(orderPayload));

  // Customer cannot increase stock or spoof signatureVerified=true in batch
  const forgedBatch = custDb.batch();
  forgedBatch.set(custDb.collection("payments").doc(orderId), {
    customerUid: CUSTOMER_UID,
    customerName: "Alice Homeowner",
    providerUid: SUPPLIER_UID,
    providerName: "Dave Supplies",
    projectId: "DIRECT_MATERIAL_ORDER",
    quotationId: "DIRECT_MATERIAL_ORDER",
    description: "Material Order SB-ORD-1001",
    amount: 4720,
    paymentMethod: "RAZORPAY_QR",
    orderId,
    transactionRef: "rzp_qr_889911",
    signatureVerified: true,
    status: "SUCCESS",
    participantUids: [CUSTOMER_UID, SUPPLIER_UID],
    createdAt: pastDate(500),
    updatedAt: pastDate(500),
  });
  forgedBatch.set(custDb.collection("material_orders").doc(orderId), orderPayload);
  forgedBatch.update(custDb.collection("materials").doc("mat_cement"), {
    stockQuantity: 40,
    available: true,
    updatedAt: pastDate(500),
  });
  await assertFails(forgedBatch.commit());

  // Valid customer atomic batch (signatureVerified=false): Payment + MaterialOrder + Stock decrement SUCCEEDS
  const custMatBatch = custDb.batch();
  custMatBatch.set(custDb.collection("payments").doc("ord_mat_cust_1"), {
    customerUid: CUSTOMER_UID,
    customerName: "Alice Homeowner",
    providerUid: SUPPLIER_UID,
    providerName: "Dave Supplies",
    projectId: "DIRECT_MATERIAL_ORDER",
    quotationId: "DIRECT_MATERIAL_ORDER",
    description: "Material Order SB-ORD-CUST1",
    amount: 4720,
    paymentMethod: "MOCK_DEMO",
    paymentMode: "MOCK",
    paymentStatus: "SIMULATED_SUCCESS",
    mockTransactionId: "mock_txn_cust_1",
    orderId: "ord_mat_cust_1",
    transactionRef: "mock_txn_cust_1",
    signatureVerified: false,
    verificationSource: "MOCK_DEMO_IN_APP",
    status: "SUCCESS",
    participantUids: [CUSTOMER_UID, SUPPLIER_UID],
    createdAt: pastDate(500),
    updatedAt: pastDate(500),
  });
  custMatBatch.set(custDb.collection("material_orders").doc("ord_mat_cust_1"), {
    ...orderPayload,
    orderNumber: "SB-ORD-CUST1",
    paymentId: "ord_mat_cust_1",
    transactionRef: "mock_txn_cust_1",
    paymentMode: "MOCK",
    mockTransactionId: "mock_txn_cust_1",
    paymentStatus: "SIMULATED_SUCCESS",
  });
  custMatBatch.update(custDb.collection("materials").doc("mat_cement"), {
    stockQuantity: 45,
    available: true,
    updatedAt: pastDate(500),
  });
  await assertSucceeds(custMatBatch.commit());

  // Verified backend/admin atomic batch: Payment + MaterialOrder + Stock decrement SUCCEEDS
  const adminBatch = adminDb.batch();
  adminBatch.set(adminDb.collection("payments").doc(orderId), {
    customerUid: CUSTOMER_UID,
    customerName: "Alice Homeowner",
    providerUid: SUPPLIER_UID,
    providerName: "Dave Supplies",
    projectId: "DIRECT_MATERIAL_ORDER",
    quotationId: "DIRECT_MATERIAL_ORDER",
    description: "Material Order SB-ORD-1001",
    amount: 4720,
    paymentMethod: "RAZORPAY_TEST_CHECKOUT",
    orderId,
    transactionRef: "rzp_qr_889911",
    signatureVerified: true,
    verificationSource: "BACKEND_HMAC_AND_API",
    status: "SUCCESS",
    participantUids: [CUSTOMER_UID, SUPPLIER_UID],
    createdAt: pastDate(500),
    updatedAt: pastDate(500),
  });
  adminBatch.set(adminDb.collection("material_orders").doc(orderId), orderPayload);
  adminBatch.update(adminDb.collection("materials").doc("mat_cement"), {
    stockQuantity: 40,
    available: true,
    updatedAt: pastDate(500),
  });
  await assertSucceeds(adminBatch.commit());

  // Customer cannot tamper with price of existing material
  await assertFails(
    custDb.collection("materials").doc("mat_cement").update({
      price: 1,
      updatedAt: pastDate(200),
    })
  );

  // Customer cannot self-advance orderStatus to DELIVERED
  await assertFails(
    custDb.collection("material_orders").doc(orderId).update({
      orderStatus: "DELIVERED",
      updatedAt: pastDate(200),
    })
  );

  // Third-party user cannot read or update the order
  await assertFails(otherDb.collection("material_orders").doc(orderId).get());

  // Supplier advances order to DISPATCHED with tracking details
  await assertSucceeds(
    supDb.collection("material_orders").doc(orderId).update({
      orderStatus: "DISPATCHED",
      estimatedDeliveryDate: "Tomorrow, 4 PM",
      deliveryPartner: "SafeXpress Cement Logistics",
      trackingId: "TRK-99201",
      dispatchRemarks: "Loaded 10 bags with tarpaulin cover",
      statusHistory: [
        ...orderPayload.statusHistory,
        {
          status: "DISPATCHED",
          title: "Dispatched",
          remarks: "Loaded 10 bags",
          updatedByUid: SUPPLIER_UID,
          updatedByName: "Dave Supplies",
          timestampEpochMs: Date.now() - 1000,
        },
      ],
      updatedAt: pastDate(200),
    })
  );

  // Admin can intervene and mark DELIVERED
  await assertSucceeds(
    adminDb.collection("material_orders").doc(orderId).update({
      orderStatus: "DELIVERED",
      dispatchRemarks: "Admin confirmed site delivery",
      updatedAt: pastDate(100),
    })
  );
});

test("Contractor-only construction installment plans, bulk material rules, and durable pending_checkouts", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(CUSTOMER_UID).set({
      uid: CUSTOMER_UID,
      fullName: "Alice Homeowner",
      email: "alice@example.com",
      role: "CUSTOMER",
      accessStatus: "APPROVED",
      createdAt: pastDate(10000),
      updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(CONTRACTOR_UID).set({
      uid: CONTRACTOR_UID,
      fullName: "Charlie Builder",
      email: "charlie@example.com",
      role: "CONTRACTOR",
      accessStatus: "APPROVED",
      createdAt: pastDate(10000),
      updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(DESIGNER_UID).set({
      uid: DESIGNER_UID,
      fullName: "Bob Architect",
      email: "bob@example.com",
      role: "DESIGNER",
      accessStatus: "APPROVED",
      createdAt: pastDate(10000),
      updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(SUPPLIER_UID).set({
      uid: SUPPLIER_UID,
      fullName: "Dave Supplies",
      email: "dave@example.com",
      role: "SUPPLIER",
      accessStatus: "APPROVED",
      createdAt: pastDate(10000),
      updatedAt: pastDate(10000),
    });
    await db.collection("projects").doc("proj_inst").set({
      customerUid: CUSTOMER_UID,
      customerName: "Alice Homeowner",
      name: "Oakridge Residence",
      location: "Bengaluru",
      plotArea: 2400,
      areaUnit: "SQ_FT",
      propertyType: "VILLA",
      floors: 2,
      budget: 6000000,
      status: "CONSTRUCTION_STARTED",
      progressPercent: 45,
      participantUids: [CUSTOMER_UID, CONTRACTOR_UID, DESIGNER_UID],
      createdAt: pastDate(9000),
      updatedAt: pastDate(9000),
    });
    await db.collection("service_requests").doc("req_con").set({
      customerUid: CUSTOMER_UID,
      customerName: "Alice Homeowner",
      providerUid: CONTRACTOR_UID,
      providerName: "Charlie Builder",
      providerType: "CONTRACTOR",
      projectId: "proj_inst",
      projectName: "Oakridge Residence",
      requirements: "Turnkey construction",
      status: "QUOTED",
      participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
      createdAt: pastDate(8000),
      updatedAt: pastDate(8000),
    });
    await db.collection("service_requests").doc("req_des").set({
      customerUid: CUSTOMER_UID,
      customerName: "Alice Homeowner",
      providerUid: DESIGNER_UID,
      providerName: "Bob Architect",
      providerType: "DESIGNER",
      projectId: "proj_inst",
      projectName: "Oakridge Residence",
      requirements: "Design package",
      status: "ACCEPTED",
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(8000),
      updatedAt: pastDate(8000),
    });
    await db.collection("quotations").doc("quote_des").set({
      requestId: "req_des",
      projectId: "proj_inst",
      projectName: "Oakridge Residence",
      customerUid: CUSTOMER_UID,
      customerName: "Alice Homeowner",
      providerUid: DESIGNER_UID,
      providerName: "Bob Architect",
      providerType: "DESIGNER",
      quotedPrice: 120000,
      description: "Full design drawings",
      validityDate: "30 Days",
      status: "ACCEPTED",
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(7000),
      updatedAt: pastDate(7000),
    });
  });

  const custDb = testEnv.authenticatedContext(CUSTOMER_UID).firestore();
  const conDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const desDb = testEnv.authenticatedContext(DESIGNER_UID).firestore();
  const supDb = testEnv.authenticatedContext(SUPPLIER_UID).firestore();

  // Supplier bulk rules: maxOrderQuantity < minOrderQuantity is DENIED
  await assertFails(
    supDb.collection("materials").doc("mat_bad_bulk").set({
      supplierUid: SUPPLIER_UID,
      supplierName: "Dave Supplies",
      category: "CEMENT",
      productName: "Bad Bulk Cement",
      price: 400,
      unit: "per bag",
      stockQuantity: 500,
      minOrderQuantity: 50,
      maxOrderQuantity: 20,
      available: true,
      createdAt: pastDate(1000),
      updatedAt: pastDate(1000),
    })
  );

  // Supplier bulk material with valid MOQ, max limit, and bulk tier SUCCEEDS
  await assertSucceeds(
    supDb.collection("materials").doc("mat_good_bulk").set({
      supplierUid: SUPPLIER_UID,
      supplierName: "Dave Supplies",
      category: "CEMENT",
      productName: "Bulk OPC 53 Cement",
      price: 400,
      unit: "per bag",
      stockQuantity: 1000,
      minOrderQuantity: 10,
      maxOrderQuantity: 500,
      bulkMinQuantity: 100,
      bulkDiscountPercent: 5,
      available: true,
      createdAt: pastDate(1000),
      updatedAt: pastDate(1000),
    })
  );

  // Designer CANNOT enable installments on quotation
  await assertFails(
    desDb.collection("quotations").doc("quote_des_inst").set({
      requestId: "req_des",
      projectId: "proj_inst",
      projectName: "Oakridge Residence",
      customerUid: CUSTOMER_UID,
      customerName: "Alice Homeowner",
      providerUid: DESIGNER_UID,
      providerName: "Bob Architect",
      providerType: "DESIGNER",
      quotedPrice: 120000,
      description: "Design with disallowed installments",
      validityDate: "30 Days",
      installmentsEnabled: true,
      installmentCount: 2,
      status: "PENDING",
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(1000),
      updatedAt: pastDate(1000),
    })
  );

  // Contractor CAN enable up to 3 installments on quotation
  await assertSucceeds(
    conDb.collection("quotations").doc("quote_con").set({
      requestId: "req_con",
      projectId: "proj_inst",
      projectName: "Oakridge Residence",
      customerUid: CUSTOMER_UID,
      customerName: "Alice Homeowner",
      providerUid: CONTRACTOR_UID,
      providerName: "Charlie Builder",
      providerType: "CONTRACTOR",
      quotedPrice: 300000,
      description: "Stage-wise structural turnkey build",
      validityDate: "30 Days",
      installmentsEnabled: true,
      installmentCount: 3,
      installmentSchedule: [
        { installmentIndex: 1, title: "Booking", amount: 100000, dueDate: "2026-12-01" },
        { installmentIndex: 2, title: "Foundation", amount: 100000, dueDate: "2027-01-01" },
        { installmentIndex: 3, title: "Handover", amount: 100000, dueDate: "2027-02-01" },
      ],
      paidAmount: 0,
      paidInstallmentsCount: 0,
      status: "PENDING",
      participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
      createdAt: pastDate(1000),
      updatedAt: pastDate(1000),
    })
  );

  await assertSucceeds(
    custDb.collection("quotations").doc("quote_con").update({
      status: "ACCEPTED",
      updatedAt: pastDate(800),
    })
  );

  // Customer CANNOT create an installment plan for a DESIGNER quotation
  await assertFails(
    custDb.collection("installment_plans").doc("quote_des").set({
      quotationId: "quote_des",
      projectId: "proj_inst",
      projectName: "Oakridge Residence",
      customerUid: CUSTOMER_UID,
      customerName: "Alice Homeowner",
      contractorUid: DESIGNER_UID,
      contractorName: "Bob Architect",
      providerType: "CONTRACTOR",
      totalAmount: 120000,
      paidAmount: 0,
      installmentCount: 2,
      paidInstallmentsCount: 0,
      installments: [
        { index: 1, title: "Part 1", amount: 60000, dueDate: "2026-12-01", status: "PENDING" },
        { index: 2, title: "Part 2", amount: 60000, dueDate: "2027-01-01", status: "PENDING" },
      ],
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(600),
      updatedAt: pastDate(600),
    })
  );

  // Customer creates valid Contractor installment plan
  await assertSucceeds(
    custDb.collection("installment_plans").doc("quote_con").set({
      quotationId: "quote_con",
      projectId: "proj_inst",
      projectName: "Oakridge Residence",
      customerUid: CUSTOMER_UID,
      customerName: "Alice Homeowner",
      contractorUid: CONTRACTOR_UID,
      contractorName: "Charlie Builder",
      providerType: "CONTRACTOR",
      totalAmount: 300000,
      paidAmount: 0,
      installmentCount: 3,
      paidInstallmentsCount: 0,
      installments: [
        { index: 1, title: "Booking", amount: 100000, dueDate: "2026-12-01", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
        { index: 2, title: "Foundation", amount: 100000, dueDate: "2027-01-01", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
        { index: 3, title: "Handover", amount: 100000, dueDate: "2027-02-01", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
      ],
      participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
      createdAt: pastDate(600),
      updatedAt: pastDate(600),
    })
  );

  // Durable pending_checkout lifecycle for customer
  await assertSucceeds(
    custDb.collection("pending_checkouts").doc("chk_inst_1").set({
      checkoutType: "INSTALLMENT",
      orderId: "chk_inst_1",
      orderNumber: "SB-INST-1",
      customerUid: CUSTOMER_UID,
      customerName: "Alice Homeowner",
      payeeUid: CONTRACTOR_UID,
      payeeName: "Charlie Builder",
      projectId: "proj_inst",
      projectName: "Oakridge Residence",
      quotationId: "quote_con",
      installmentPlanId: "quote_con",
      installmentIndex: 1,
      totalAmount: 100000,
      liveApiBacked: true,
      status: "PENDING",
      participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
      createdAt: pastDate(500),
      updatedAt: pastDate(500),
    })
  );

  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  // Customer can cancel pending checkout, but CANNOT mark PAID without backend verification
  await assertFails(
    custDb.collection("pending_checkouts").doc("chk_inst_1").update({
      status: "PAID",
      transactionRef: "pay_rzp_inst1",
      updatedAt: pastDate(200),
    })
  );
  await assertSucceeds(
    custDb.collection("pending_checkouts").doc("chk_inst_1").update({
      status: "FAILED",
      failureReason: "Card declined",
      updatedAt: pastDate(200),
    })
  );
  await assertSucceeds(
    adminDb.collection("pending_checkouts").doc("chk_inst_1").update({
      status: "PAID",
      transactionRef: "pay_rzp_inst1",
      failureReason: "",
      updatedAt: pastDate(180),
    })
  );

  // Customer CANNOT mark Installment 2 PAID while Installment 1 is unpaid (sequential rule)
  await assertFails(
    custDb.collection("installment_plans").doc("quote_con").update({
      paidAmount: 100000,
      paidInstallmentsCount: 1,
      installments: [
        { index: 1, title: "Booking", amount: 100000, dueDate: "2026-12-01", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
        { index: 2, title: "Foundation", amount: 100000, dueDate: "2027-01-01", status: "PAID", paymentId: "pay_forge", transactionRef: "pay_rzp_forge", paidAtEpochMs: Date.now() },
        { index: 3, title: "Handover", amount: 100000, dueDate: "2027-02-01", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
      ],
      updatedAt: pastDate(150),
    })
  );

  // Customer CAN mark unpaid Installment 1 as FAILED without altering paidAmount
  await assertSucceeds(
    custDb.collection("installment_plans").doc("quote_con").update({
      installments: [
        { index: 1, title: "Booking", amount: 100000, dueDate: "2026-12-01", status: "FAILED", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
        { index: 2, title: "Foundation", amount: 100000, dueDate: "2027-01-01", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
        { index: 3, title: "Handover", amount: 100000, dueDate: "2027-02-01", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
      ],
      updatedAt: pastDate(140),
    })
  );

  // Sequential installment rule even for backend/admin: CANNOT skip Installment 1 and mark Installment 2 PAID directly
  await assertFails(
    adminDb.collection("installment_plans").doc("quote_con").update({
      paidAmount: 100000,
      paidInstallmentsCount: 1,
      installments: [
        { index: 1, title: "Booking", amount: 100000, dueDate: "2026-12-01", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
        { index: 2, title: "Foundation", amount: 100000, dueDate: "2027-01-01", status: "PAID", paymentId: "pay_skip", transactionRef: "pay_rzp_skip", paidAtEpochMs: Date.now() },
        { index: 3, title: "Handover", amount: 100000, dueDate: "2027-02-01", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
      ],
      updatedAt: pastDate(130),
    })
  );

  // Payment record for installment 2 fails while installment 1 is unpaid
  await assertFails(
    adminDb.collection("payments").doc("pay_inst_skip").set({
      customerUid: CUSTOMER_UID,
      customerName: "Alice Homeowner",
      providerUid: CONTRACTOR_UID,
      providerName: "Charlie Builder",
      projectId: "proj_inst",
      quotationId: "quote_con",
      installmentPlanId: "quote_con",
      installmentIndex: 2,
      description: "Skipped Installment 2",
      amount: 100000,
      paymentMethod: "RAZORPAY_TEST",
      orderId: "pay_inst_skip",
      transactionRef: "pay_rzp_skip",
      status: "SUCCESS",
      participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
      createdAt: pastDate(130),
      updatedAt: pastDate(130),
    })
  );

  // Customer direct atomic payment for Installment #1 (payment + installment_plans + quotation) succeeds
  const inst1Batch = custDb.batch();
  inst1Batch.set(custDb.collection("payments").doc("pay_inst_cust_1"), {
    customerUid: CUSTOMER_UID,
    customerName: "Alice Homeowner",
    providerUid: CONTRACTOR_UID,
    providerName: "Charlie Builder",
    projectId: "proj_inst",
    quotationId: "quote_con",
    installmentPlanId: "quote_con",
    installmentIndex: 1,
    description: "Installment 1 Booking",
    amount: 100000,
    paymentMethod: "MOCK_DEMO",
    orderId: "pay_inst_cust_1",
    transactionRef: "mock_txn_i1",
    paymentMode: "MOCK",
    paymentStatus: "SIMULATED_SUCCESS",
    mockTransactionId: "mock_txn_i1",
    signatureVerified: false,
    verificationSource: "MOCK_DEMO_IN_APP",
    status: "SUCCESS",
    participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
    createdAt: pastDate(110),
    updatedAt: pastDate(110),
  });
  inst1Batch.update(custDb.collection("installment_plans").doc("quote_con"), {
    paidAmount: 100000,
    paidInstallmentsCount: 1,
    paymentMode: "MOCK",
    paymentStatus: "SIMULATED_SUCCESS",
    mockTransactionId: "mock_txn_i1",
    installments: [
      { index: 1, title: "Booking", amount: 100000, dueDate: "2026-12-01", status: "PAID", paymentId: "pay_inst_cust_1", transactionRef: "mock_txn_i1", paidAtEpochMs: Date.now() },
      { index: 2, title: "Foundation", amount: 100000, dueDate: "2027-01-01", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
      { index: 3, title: "Handover", amount: 100000, dueDate: "2027-02-01", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
    ],
    updatedAt: pastDate(110),
  });
  inst1Batch.update(custDb.collection("quotations").doc("quote_con"), {
    paidAmount: 100000,
    paidInstallmentsCount: 1,
    paymentMode: "MOCK",
    paymentStatus: "SIMULATED_SUCCESS",
    mockTransactionId: "mock_txn_i1",
    status: "ACCEPTED",
    updatedAt: pastDate(110),
  });
  await assertSucceeds(inst1Batch.commit());

  await assertSucceeds(
    adminDb.collection("payments").doc("pay_inst_2").set({
      customerUid: CUSTOMER_UID,
      customerName: "Alice Homeowner",
      providerUid: CONTRACTOR_UID,
      providerName: "Charlie Builder",
      projectId: "proj_inst",
      quotationId: "quote_con",
      installmentPlanId: "quote_con",
      installmentIndex: 2,
      description: "Installment 2 Foundation",
      amount: 100000,
      paymentMethod: "RAZORPAY_TEST",
      orderId: "pay_inst_2",
      transactionRef: "pay_rzp_i2",
      razorpayOrderId: "order_rzp_i2",
      razorpayPaymentId: "pay_rzp_i2",
      signatureVerified: true,
      verificationSource: "BACKEND_HMAC_AND_API",
      status: "SUCCESS",
      participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
      createdAt: pastDate(50),
      updatedAt: pastDate(50),
    })
  );
});

test("Portfolios, verified project reviews, delivery addresses, complaints, unified messaging, and supplier settlements", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(CUSTOMER_UID).set({
      uid: CUSTOMER_UID, fullName: "Alice Homeowner", email: "alice@example.com",
      role: "CUSTOMER", accessStatus: "APPROVED", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(DESIGNER_UID).set({
      uid: DESIGNER_UID, fullName: "Bob Architect", email: "bob@example.com",
      role: "DESIGNER", accessStatus: "APPROVED", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(CONTRACTOR_UID).set({
      uid: CONTRACTOR_UID, fullName: "Charlie Builder", email: "charlie@example.com",
      role: "CONTRACTOR", accessStatus: "APPROVED", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(SUPPLIER_UID).set({
      uid: SUPPLIER_UID, fullName: "Dave Supplies", email: "dave@example.com",
      role: "SUPPLIER", accessStatus: "APPROVED", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    await db.collection("projects").doc("proj_done").set({
      customerUid: CUSTOMER_UID, customerName: "Alice Homeowner", name: "Finished Villa",
      location: "Pune", plotArea: 2200, areaUnit: "SQ_FT", propertyType: "VILLA", floors: 2,
      budget: 6500000, status: "COMPLETED", progressPercent: 100,
      selectedDesignerUid: DESIGNER_UID, selectedDesignerName: "Bob Architect",
      selectedContractorUid: CONTRACTOR_UID, selectedContractorName: "Charlie Builder",
      participantUids: [CUSTOMER_UID, DESIGNER_UID, CONTRACTOR_UID],
      createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    await db.collection("projects").doc("proj_active").set({
      customerUid: CUSTOMER_UID, customerName: "Alice Homeowner", name: "Ongoing Villa",
      location: "Pune", plotArea: 1800, areaUnit: "SQ_FT", propertyType: "VILLA", floors: 1,
      budget: 3500000, status: "IN_PROGRESS", progressPercent: 40,
      selectedDesignerUid: DESIGNER_UID, selectedDesignerName: "Bob Architect",
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
  });

  const custDb = testEnv.authenticatedContext(CUSTOMER_UID).firestore();
  const desDb = testEnv.authenticatedContext(DESIGNER_UID).firestore();
  const conDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const supDb = testEnv.authenticatedContext(SUPPLIER_UID).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  // 1. Delivery address CRUD & isolation
  await assertSucceeds(
    custDb.collection("delivery_addresses").doc("addr_1").set({
      userUid: CUSTOMER_UID, name: "Alice Homeowner", mobileNumber: "9876543210",
      houseBuilding: "Plot 14, Maple Greens", street: "Baner Road", city: "Pune",
      state: "Maharashtra", pinCode: "411045", country: "India", isDefault: true,
      createdAt: pastDate(1000), updatedAt: pastDate(1000),
    })
  );
  await assertFails(otherDb.collection("delivery_addresses").doc("addr_1").get());

  // 2. Portfolio projects: Contractor succeeds, Customer fails
  await assertSucceeds(
    conDb.collection("portfolio_projects").doc("port_1").set({
      providerUid: CONTRACTOR_UID, providerType: "CONTRACTOR",
      projectName: "Skyline Duplex", location: "Kothrud, Pune",
      description: "Turnkey G+2 RCC structure with solar facade",
      completionDate: "2026-08-15", projectType: "DUPLEX",
      images: ["https://example.com/p1.jpg"],
      createdAt: pastDate(1000), updatedAt: pastDate(1000),
    })
  );
  await assertFails(
    custDb.collection("portfolio_projects").doc("port_bad").set({
      providerUid: CUSTOMER_UID, providerType: "CONTRACTOR",
      projectName: "Fake", location: "Pune", description: "Not a contractor",
      completionDate: "2026-08-15", projectType: "VILLA",
      createdAt: pastDate(1000), updatedAt: pastDate(1000),
    })
  );

  // 3. Verified reviews: active (non-completed) project fails; completed project succeeds once; duplicate fails
  await assertFails(
    custDb.collection("reviews").doc(`${CUSTOMER_UID}_proj_active`).set({
      providerUid: DESIGNER_UID, providerType: "DESIGNER",
      customerUid: CUSTOMER_UID, customerName: "Alice Homeowner",
      projectId: "proj_active", projectName: "Ongoing Villa",
      rating: 5, comment: "Premature review", reviewDate: "2026-11-28",
      moderatedHidden: false, createdAt: pastDate(1000), updatedAt: pastDate(1000),
    })
  );

  await assertSucceeds(
    custDb.collection("reviews").doc(`${CUSTOMER_UID}_proj_done`).set({
      providerUid: CONTRACTOR_UID, providerType: "CONTRACTOR",
      customerUid: CUSTOMER_UID, customerName: "Alice Homeowner",
      projectId: "proj_done", projectName: "Finished Villa",
      rating: 5, comment: "On-time delivery and strong finish.", reviewDate: "2026-11-28",
      moderatedHidden: false, createdAt: pastDate(1000), updatedAt: pastDate(1000),
    })
  );

  await assertFails(
    custDb.collection("reviews").doc(`${CUSTOMER_UID}_proj_done`).set({
      providerUid: CONTRACTOR_UID, providerType: "CONTRACTOR",
      customerUid: CUSTOMER_UID, customerName: "Alice Homeowner",
      projectId: "proj_done", projectName: "Finished Villa",
      rating: 1, comment: "Duplicate overwrite attempt", reviewDate: "2026-11-28",
      moderatedHidden: false, createdAt: pastDate(500), updatedAt: pastDate(500),
    })
  );

  await assertSucceeds(
    adminDb.collection("reviews").doc(`${CUSTOMER_UID}_proj_done`).update({
      moderatedHidden: true, moderationReason: "Audit check", updatedAt: pastDate(200),
    })
  );

  // 4. Customer Complaints & Provider Responses
  await assertSucceeds(
    custDb.collection("complaints").doc("cmp_1").set({
      customerUid: CUSTOMER_UID, customerName: "Alice Homeowner",
      targetUid: SUPPLIER_UID, targetName: "Dave Supplies", targetRole: "SUPPLIER",
      orderId: "ord_101", projectId: "", subject: "Damaged cement bags",
      description: "4 bags arrived wet near seal.", status: "OPEN",
      providerResponse: "", adminNote: "", participantUids: [CUSTOMER_UID, SUPPLIER_UID],
      createdAt: pastDate(1000), updatedAt: pastDate(1000),
    })
  );
  await assertFails(otherDb.collection("complaints").doc("cmp_1").get());
  await assertSucceeds(
    supDb.collection("complaints").doc("cmp_1").update({
      status: "IN_PROGRESS",
      providerResponse: "Replacement dispatch scheduled tomorrow morning.",
      updatedAt: pastDate(500),
    })
  );

  // 5. Unified Messaging (participant-only + Admin)
  const convId = `${CUSTOMER_UID}_${DESIGNER_UID}`;
  const msgBatch = custDb.batch();
  msgBatch.set(custDb.collection("conversations").doc(convId), {
    customerUid: CUSTOMER_UID, customerName: "Alice Homeowner",
    professionalUid: DESIGNER_UID, professionalName: "Bob Architect", professionalRole: "DESIGNER",
    relatedProjectId: "proj_active", relatedInquiryId: "inq_1",
    lastMessage: "Can we discuss the courtyard elevations?", lastSenderUid: CUSTOMER_UID,
    unreadByCustomer: 0, unreadByProfessional: 1,
    participantUids: [CUSTOMER_UID, DESIGNER_UID],
    createdAt: pastDate(1000), updatedAt: pastDate(1000),
  });
  msgBatch.set(custDb.collection("conversations").doc(convId).collection("messages").doc("msg_1"), {
    conversationId: convId, senderUid: CUSTOMER_UID, senderName: "Alice Homeowner", senderRole: "CUSTOMER",
    text: "Can we discuss the courtyard elevations?", messageType: "INQUIRY",
    relatedProjectId: "proj_active", relatedInquiryId: "inq_1",
    readByCustomer: true, readByProfessional: false,
    participantUids: [CUSTOMER_UID, DESIGNER_UID],
    createdAt: pastDate(1000),
  });
  await assertSucceeds(msgBatch.commit());
  await assertFails(otherDb.collection("conversations").doc(convId).get());
  await assertFails(otherDb.collection("conversations").doc(convId).collection("messages").doc("msg_1").get());
  await assertSucceeds(desDb.collection("conversations").doc(convId).collection("messages").doc("msg_1").get());

  // 6. Supplier Settlements: customer forgery is denied; backend/admin verified commit succeeds
  const settleOrderId = "ord_settle_1";
  const settlePayDoc = {
    customerUid: CUSTOMER_UID, customerName: "Alice Homeowner",
    providerUid: SUPPLIER_UID, providerName: "Dave Supplies",
    projectId: "DIRECT_MATERIAL_ORDER", quotationId: "DIRECT_MATERIAL_ORDER",
    description: "Material Order SB-ORD-S1", amount: 5900,
    paymentMethod: "RAZORPAY_TEST_CHECKOUT", orderId: settleOrderId,
    transactionRef: "pay_rzp_settle_1", razorpayOrderId: "order_rzp_s1",
    razorpayPaymentId: "pay_rzp_settle_1", signatureVerified: true,
    verificationSource: "BACKEND_HMAC_AND_API", status: "SUCCESS",
    participantUids: [CUSTOMER_UID, SUPPLIER_UID],
    createdAt: pastDate(1000), updatedAt: pastDate(1000),
  };
  const settleOrderDoc = {
    orderNumber: "SB-ORD-S1", customerUid: CUSTOMER_UID, customerName: "Alice Homeowner",
    supplierUid: SUPPLIER_UID, supplierName: "Dave Supplies",
    deliveryAddress: "Baner Road, Pune",
    items: [{ materialId: "mat_1", productName: "Steel", category: "STEEL", unit: "kg", unitPrice: 500, quantity: 10, lineTotal: 5000 }],
    subtotal: 5000, deliveryCharge: 0, gstAmount: 900, totalAmount: 5900,
    paymentId: settleOrderId, transactionRef: "pay_rzp_settle_1",
    razorpayOrderId: "order_rzp_s1", razorpayPaymentId: "pay_rzp_settle_1",
    paymentStatus: "SUCCESS", orderStatus: "PAYMENT_CONFIRMED",
    statusHistory: [{ status: "PAYMENT_CONFIRMED", title: "Confirmed", remarks: "Paid", updatedByUid: CUSTOMER_UID, updatedByName: "Alice", timestampEpochMs: Date.now() - 2000 }],
    participantUids: [CUSTOMER_UID, SUPPLIER_UID],
    createdAt: pastDate(1000), updatedAt: pastDate(1000),
  };
  const settleDoc = {
    supplierUid: SUPPLIER_UID, supplierName: "Dave Supplies",
    orderId: settleOrderId, paymentId: settleOrderId, razorpayPaymentId: "pay_rzp_settle_1",
    orderAmount: 5900, platformCommission: 295, supplierPayableAmount: 5605,
    settlementStatus: "PENDING", settlementDate: "", settlementReferenceId: "",
    createdAt: pastDate(1000), updatedAt: pastDate(1000),
  };

  // Standalone forged settlement without atomic SUCCESS payment is DENIED
  await assertFails(custDb.collection("settlements").doc("settle_unpaid").set({
    ...settleDoc,
    orderId: "settle_unpaid",
    paymentId: "settle_unpaid",
  }));

  // Customer atomic checkout batch (Payment + MaterialOrder + PENDING Settlement) SUCCEEDS
  const custSettleBatch = custDb.batch();
  custSettleBatch.set(custDb.collection("payments").doc(settleOrderId), {
    ...settlePayDoc,
    signatureVerified: false,
    verificationSource: "IN_APP_RAZORPAY_TEST",
  });
  custSettleBatch.set(custDb.collection("material_orders").doc(settleOrderId), settleOrderDoc);
  custSettleBatch.set(custDb.collection("settlements").doc(settleOrderId), settleDoc);
  await assertSucceeds(custSettleBatch.commit());

  // Supplier can read own settlement, cannot self-settle
  await assertSucceeds(supDb.collection("settlements").doc(settleOrderId).get());
  await assertFails(
    supDb.collection("settlements").doc(settleOrderId).update({
      settlementStatus: "SETTLED", settlementDate: "2026-11-28", settlementReferenceId: "UTR123", updatedAt: pastDate(500),
    })
  );

  // Admin cannot mark SETTLED without reference ID / date
  await assertFails(
    adminDb.collection("settlements").doc(settleOrderId).update({
      settlementStatus: "SETTLED", settlementDate: "", settlementReferenceId: "", updatedAt: pastDate(500),
    })
  );

  // Admin marks SETTLED with valid reference ID & date (verified payment exists)
  await assertSucceeds(
    adminDb.collection("settlements").doc(settleOrderId).update({
      settlementStatus: "SETTLED", settlementDate: "2026-11-28", settlementReferenceId: "NEFT-8899001", updatedAt: pastDate(400),
    })
  );
});

test("Mock payment records enforce paymentMode MOCK and SIMULATED_SUCCESS zero-trust rules", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(CUSTOMER_UID).set({
      uid: CUSTOMER_UID, fullName: "Alice Homeowner", email: "alice@example.com",
      role: "CUSTOMER", accessStatus: "APPROVED", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    await db.collection("pending_checkouts").doc("chk_mock_1").set({
      checkoutType: "MATERIAL", orderId: "chk_mock_1", orderNumber: "SB-MOCK-1",
      customerUid: CUSTOMER_UID, customerName: "Alice Homeowner",
      payeeUid: SUPPLIER_UID, payeeName: "Dave Supplies",
      totalAmount: 5900, liveApiBacked: false, status: "PENDING",
      participantUids: [CUSTOMER_UID, SUPPLIER_UID],
      createdAt: pastDate(5000), updatedAt: pastDate(5000),
    });
  });

  const custDb = testEnv.authenticatedContext(CUSTOMER_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  // Customer CANNOT forge MOCK / SIMULATED_SUCCESS with PENDING status or standalone pending_checkouts PAID
  await assertFails(
    custDb.collection("payments").doc("chk_mock_forged").set({
      customerUid: CUSTOMER_UID, customerName: "Alice Homeowner",
      providerUid: SUPPLIER_UID, providerName: "Dave Supplies",
      projectId: "DIRECT_MATERIAL_ORDER", quotationId: "DIRECT_MATERIAL_ORDER",
      description: "Forged Mock Order", amount: 5900,
      paymentMethod: "MOCK_DEMO", orderId: "chk_mock_forged",
      transactionRef: "mock_txn_forged_1", mockTransactionId: "mock_txn_forged_1",
      paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS",
      status: "PENDING", participantUids: [CUSTOMER_UID, SUPPLIER_UID],
      createdAt: pastDate(1000), updatedAt: pastDate(1000),
    })
  );
  await assertFails(
    custDb.collection("pending_checkouts").doc("chk_mock_1").update({
      status: "PAID",
      paymentMode: "MOCK",
      paymentStatus: "SIMULATED_SUCCESS",
      mockTransactionId: "mock_txn_forged_1",
      updatedAt: pastDate(500),
    })
  );

  // Customer in-app atomic commit with MOCK + SIMULATED_SUCCESS + MaterialOrder + pending_checkouts PAID succeeds atomically
  const mockBatch = custDb.batch();
  mockBatch.set(custDb.collection("payments").doc("chk_mock_1"), {
    customerUid: CUSTOMER_UID, customerName: "Alice Homeowner",
    providerUid: SUPPLIER_UID, providerName: "Dave Supplies",
    projectId: "DIRECT_MATERIAL_ORDER", quotationId: "DIRECT_MATERIAL_ORDER",
    description: "Material Order SB-MOCK-1", amount: 5900,
    paymentMethod: "MOCK_DEMO", orderId: "chk_mock_1",
    transactionRef: "mock_txn_170000_ab12", mockTransactionId: "mock_txn_170000_ab12",
    paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS",
    signatureVerified: false, verificationSource: "MOCK_DEMO_IN_APP",
    status: "SUCCESS", participantUids: [CUSTOMER_UID, SUPPLIER_UID],
    createdAt: pastDate(400), updatedAt: pastDate(400),
  });
  mockBatch.set(custDb.collection("material_orders").doc("chk_mock_1"), {
    orderNumber: "SB-MOCK-1", customerUid: CUSTOMER_UID, customerName: "Alice Homeowner",
    supplierUid: SUPPLIER_UID, supplierName: "Dave Supplies",
    deliveryAddress: "Baner Road, Pune",
    items: [{ materialId: "mat_1", productName: "Steel", category: "STEEL", unit: "kg", unitPrice: 500, quantity: 10, lineTotal: 5000 }],
    subtotal: 5000, deliveryCharge: 0, gstAmount: 900, totalAmount: 5900,
    paymentId: "chk_mock_1", transactionRef: "mock_txn_170000_ab12",
    paymentMode: "MOCK", mockTransactionId: "mock_txn_170000_ab12",
    paymentStatus: "SIMULATED_SUCCESS", orderStatus: "PAYMENT_CONFIRMED",
    statusHistory: [{ status: "PAYMENT_CONFIRMED", title: "Payment Confirmed (Demo)", remarks: "Mock demo payment", updatedByUid: CUSTOMER_UID, updatedByName: "Alice", timestampEpochMs: Date.now() - 2000 }],
    participantUids: [CUSTOMER_UID, SUPPLIER_UID],
    createdAt: pastDate(400), updatedAt: pastDate(400),
  });
  mockBatch.update(custDb.collection("pending_checkouts").doc("chk_mock_1"), {
    status: "PAID",
    paymentMode: "MOCK",
    paymentStatus: "SIMULATED_SUCCESS",
    mockTransactionId: "mock_txn_170000_ab12",
    transactionRef: "mock_txn_170000_ab12",
    failureReason: "",
    updatedAt: pastDate(400),
  });
  await assertSucceeds(mockBatch.commit());
});

test("Customer direct 4-document installment transaction (payments + installment_plans + quotations + pending_checkouts) and FAILED retry", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(CUSTOMER_UID).set({
      uid: CUSTOMER_UID, fullName: "Harsh Customer", email: "ubaleharsh675@gmail.com",
      role: "CUSTOMER", accessStatus: "APPROVED", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    await db.collection("quotations").doc("plan_4doc").set({
      requestId: "req_4doc", projectId: "proj_4doc", projectName: "1BHK",
      customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
      providerUid: CONTRACTOR_UID, providerName: "WSS Construction Pvt. Ltd.",
      providerType: "CONTRACTOR", quotedPrice: 25000000,
      description: "w", validityDate: "",
      status: "ACCEPTED", installmentsEnabled: true, installmentCount: 3,
      paidAmount: 0, paidInstallmentsCount: 0,
      participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
      createdAt: pastDate(8000), updatedAt: pastDate(8000),
    });
    await db.collection("installment_plans").doc("plan_4doc").set({
      quotationId: "plan_4doc", projectId: "proj_4doc", projectName: "1BHK",
      customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
      contractorUid: CONTRACTOR_UID, contractorName: "WSS Construction Pvt. Ltd.",
      providerType: "CONTRACTOR", totalAmount: 25000000,
      paidAmount: 0, installmentCount: 3, paidInstallmentsCount: 0,
      installments: [
        { index: 1, title: "Advance & Foundation (40%)", amount: 10000000, dueDate: "On Confirmation", status: "FAILED", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
        { index: 2, title: "Superstructure Stage (35%)", amount: 8750000, dueDate: "Within 30 Days", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
        { index: 3, title: "Finishing & Handover (25%)", amount: 6250000, dueDate: "Within 60 Days", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
      ],
      participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
      createdAt: pastDate(7000), updatedAt: pastDate(7000),
    });
    await db.collection("pending_checkouts").doc("ord_inst1_retry").set({
      checkoutType: "INSTALLMENT", orderId: "ord_inst1_retry", orderNumber: "SB-INST-R1",
      customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
      payeeUid: CONTRACTOR_UID, payeeName: "WSS Construction Pvt. Ltd.",
      projectId: "proj_4doc", projectName: "1BHK",
      quotationId: "plan_4doc", installmentPlanId: "plan_4doc", installmentIndex: 1,
      totalAmount: 10000000, liveApiBacked: false, status: "PENDING",
      participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
      createdAt: pastDate(5000), updatedAt: pastDate(5000),
    });
  });

  const custDb = testEnv.authenticatedContext(CUSTOMER_UID).firestore();

  // Exact 4-doc transaction matching SmartBuildRepository.confirmInstallmentPayment for Installment #1 (RAZORPAY fallback)
  const batch1 = custDb.batch();
  batch1.set(custDb.collection("payments").doc("ord_inst1_retry"), {
    customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
    providerUid: CONTRACTOR_UID, providerName: "WSS Construction Pvt. Ltd.",
    projectId: "proj_4doc", quotationId: "plan_4doc",
    installmentPlanId: "plan_4doc", installmentIndex: 1,
    description: "WSS Construction Pvt. Ltd. - Installment #1 (1BHK)",
    amount: 10000000, paymentMethod: "RAZORPAY_TEST",
    orderId: "ord_inst1_retry", transactionRef: "rzp_test_t1",
    razorpayOrderId: "", razorpayPaymentId: "rzp_test_t1", razorpaySignature: "",
    signatureVerified: false, verificationSource: "IN_APP_RAZORPAY_TEST",
    paymentMode: "RAZORPAY", paymentStatus: "SUCCESS",
    status: "SUCCESS", participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
    createdAt: pastDate(200), updatedAt: pastDate(200),
  });
  batch1.update(custDb.collection("installment_plans").doc("plan_4doc"), {
    paidAmount: 10000000, paidInstallmentsCount: 1,
    paymentMode: "RAZORPAY", paymentStatus: "SUCCESS",
    installments: [
      { index: 1, title: "Advance & Foundation (40%)", amount: 10000000, dueDate: "On Confirmation", status: "PAID", paymentId: "ord_inst1_retry", transactionRef: "rzp_test_t1", paidAtEpochMs: Date.now() },
      { index: 2, title: "Superstructure Stage (35%)", amount: 8750000, dueDate: "Within 30 Days", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
      { index: 3, title: "Finishing & Handover (25%)", amount: 6250000, dueDate: "Within 60 Days", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
    ],
    updatedAt: pastDate(200),
  });
  batch1.update(custDb.collection("quotations").doc("plan_4doc"), {
    paidAmount: 10000000, paidInstallmentsCount: 1,
    status: "ACCEPTED", paymentMode: "RAZORPAY", paymentStatus: "SUCCESS",
    updatedAt: pastDate(200),
  });
  batch1.update(custDb.collection("pending_checkouts").doc("ord_inst1_retry"), {
    status: "PAID", transactionRef: "rzp_test_t1",
    paymentMode: "RAZORPAY", paymentStatus: "SUCCESS",
    razorpayOrderId: "", razorpayPaymentId: "rzp_test_t1", razorpaySignature: "",
    failureReason: "", updatedAt: pastDate(200),
  });
  await assertSucceeds(batch1.commit());

  // Installment #2 via Pay Now (Demo) across all 4 documents
  await assertSucceeds(
    custDb.collection("pending_checkouts").doc("ord_inst2_demo").set({
      checkoutType: "INSTALLMENT", orderId: "ord_inst2_demo", orderNumber: "SB-INST-D2",
      customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
      payeeUid: CONTRACTOR_UID, payeeName: "WSS Construction Pvt. Ltd.",
      projectId: "proj_4doc", projectName: "1BHK",
      quotationId: "plan_4doc", installmentPlanId: "plan_4doc", installmentIndex: 2,
      totalAmount: 8750000, liveApiBacked: false, status: "PENDING",
      participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
      createdAt: pastDate(150), updatedAt: pastDate(150),
    })
  );
  const batch2 = custDb.batch();
  batch2.set(custDb.collection("payments").doc("ord_inst2_demo"), {
    customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
    providerUid: CONTRACTOR_UID, providerName: "WSS Construction Pvt. Ltd.",
    projectId: "proj_4doc", quotationId: "plan_4doc",
    installmentPlanId: "plan_4doc", installmentIndex: 2,
    description: "WSS Construction Pvt. Ltd. - Installment #2 (1BHK)",
    amount: 8750000, paymentMethod: "MOCK_DEMO",
    orderId: "ord_inst2_demo", transactionRef: "mock_txn_i2",
    razorpayOrderId: "", razorpayPaymentId: "", razorpaySignature: "",
    signatureVerified: false, verificationSource: "MOCK_DEMO_IN_APP",
    paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS", mockTransactionId: "mock_txn_i2",
    status: "SUCCESS", participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
    createdAt: pastDate(100), updatedAt: pastDate(100),
  });
  batch2.update(custDb.collection("installment_plans").doc("plan_4doc"), {
    paidAmount: 18750000, paidInstallmentsCount: 2,
    paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS", mockTransactionId: "mock_txn_i2",
    installments: [
      { index: 1, title: "Advance & Foundation (40%)", amount: 10000000, dueDate: "On Confirmation", status: "PAID", paymentId: "ord_inst1_retry", transactionRef: "rzp_test_t1", paidAtEpochMs: Date.now() - 1000 },
      { index: 2, title: "Superstructure Stage (35%)", amount: 8750000, dueDate: "Within 30 Days", status: "PAID", paymentId: "ord_inst2_demo", transactionRef: "mock_txn_i2", paidAtEpochMs: Date.now() },
      { index: 3, title: "Finishing & Handover (25%)", amount: 6250000, dueDate: "Within 60 Days", status: "PENDING", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
    ],
    updatedAt: pastDate(100),
  });
  batch2.update(custDb.collection("quotations").doc("plan_4doc"), {
    paidAmount: 18750000, paidInstallmentsCount: 2,
    status: "ACCEPTED", paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS", mockTransactionId: "mock_txn_i2",
    updatedAt: pastDate(100),
  });
  batch2.update(custDb.collection("pending_checkouts").doc("ord_inst2_demo"), {
    status: "PAID", transactionRef: "mock_txn_i2",
    paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS", mockTransactionId: "mock_txn_i2",
    razorpayOrderId: "", razorpayPaymentId: "", razorpaySignature: "",
    failureReason: "", updatedAt: pastDate(100),
  });
  await assertSucceeds(batch2.commit());

  // Installment #3 transitions quotation status to PAID after an initial FAILED payment update on the same orderId
  await assertSucceeds(
    custDb.collection("pending_checkouts").doc("ord_inst3_retry").set({
      checkoutType: "INSTALLMENT", orderId: "ord_inst3_retry", orderNumber: "SB-INST-R3",
      customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
      payeeUid: CONTRACTOR_UID, payeeName: "WSS Construction Pvt. Ltd.",
      projectId: "proj_4doc", projectName: "1BHK",
      quotationId: "plan_4doc", installmentPlanId: "plan_4doc", installmentIndex: 3,
      totalAmount: 6250000, liveApiBacked: false, status: "PENDING",
      participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
      createdAt: pastDate(90), updatedAt: pastDate(90),
    })
  );
  const fail3Batch = custDb.batch();
  fail3Batch.set(custDb.collection("payments").doc("ord_inst3_retry"), {
    customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
    providerUid: CONTRACTOR_UID, providerName: "WSS Construction Pvt. Ltd.",
    projectId: "proj_4doc", quotationId: "plan_4doc",
    installmentPlanId: "plan_4doc", installmentIndex: 3,
    description: "WSS Construction Pvt. Ltd. - Installment #3 (1BHK)",
    amount: 6250000, paymentMethod: "RAZORPAY_TEST",
    orderId: "ord_inst3_retry", transactionRef: "rzp_fail_i3",
    razorpayOrderId: "", razorpayPaymentId: "", razorpaySignature: "",
    signatureVerified: false, verificationSource: "IN_APP_RAZORPAY_TEST",
    status: "FAILED", participantUids: [CUSTOMER_UID, CONTRACTOR_UID],
    createdAt: pastDate(80), updatedAt: pastDate(80),
  });
  fail3Batch.update(custDb.collection("installment_plans").doc("plan_4doc"), {
    installments: [
      { index: 1, title: "Advance & Foundation (40%)", amount: 10000000, dueDate: "On Confirmation", status: "PAID", paymentId: "ord_inst1_retry", transactionRef: "rzp_test_t1", paidAtEpochMs: Date.now() - 2000 },
      { index: 2, title: "Superstructure Stage (35%)", amount: 8750000, dueDate: "Within 30 Days", status: "PAID", paymentId: "ord_inst2_demo", transactionRef: "mock_txn_i2", paidAtEpochMs: Date.now() - 1000 },
      { index: 3, title: "Finishing & Handover (25%)", amount: 6250000, dueDate: "Within 60 Days", status: "FAILED", paymentId: "", transactionRef: "", paidAtEpochMs: 0 },
    ],
    updatedAt: pastDate(80),
  });
  fail3Batch.update(custDb.collection("pending_checkouts").doc("ord_inst3_retry"), {
    status: "FAILED", transactionRef: "rzp_fail_i3",
    failureReason: "Cancelled by user", updatedAt: pastDate(80),
  });
  await assertSucceeds(fail3Batch.commit());

  const retrySuccessBatch = custDb.batch();
  retrySuccessBatch.update(custDb.collection("payments").doc("ord_inst3_retry"), {
    status: "SUCCESS", transactionRef: "mock_txn_i3",
    razorpayOrderId: "", razorpayPaymentId: "", razorpaySignature: "",
    signatureVerified: false, verificationSource: "MOCK_DEMO_IN_APP",
    paymentMethod: "MOCK_DEMO", paymentMode: "MOCK",
    paymentStatus: "SIMULATED_SUCCESS", mockTransactionId: "mock_txn_i3",
    updatedAt: pastDate(50),
  });
  retrySuccessBatch.update(custDb.collection("installment_plans").doc("plan_4doc"), {
    paidAmount: 25000000, paidInstallmentsCount: 3,
    paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS", mockTransactionId: "mock_txn_i3",
    installments: [
      { index: 1, title: "Advance & Foundation (40%)", amount: 10000000, dueDate: "On Confirmation", status: "PAID", paymentId: "ord_inst1_retry", transactionRef: "rzp_test_t1", paidAtEpochMs: Date.now() - 2000 },
      { index: 2, title: "Superstructure Stage (35%)", amount: 8750000, dueDate: "Within 30 Days", status: "PAID", paymentId: "ord_inst2_demo", transactionRef: "mock_txn_i2", paidAtEpochMs: Date.now() - 1000 },
      { index: 3, title: "Finishing & Handover (25%)", amount: 6250000, dueDate: "Within 60 Days", status: "PAID", paymentId: "ord_inst3_retry", transactionRef: "mock_txn_i3", paidAtEpochMs: Date.now() },
    ],
    updatedAt: pastDate(50),
  });
  retrySuccessBatch.update(custDb.collection("quotations").doc("plan_4doc"), {
    paidAmount: 25000000, paidInstallmentsCount: 3,
    status: "PAID", paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS", mockTransactionId: "mock_txn_i3",
    updatedAt: pastDate(50),
  });
  retrySuccessBatch.update(custDb.collection("pending_checkouts").doc("ord_inst3_retry"), {
    status: "PAID", transactionRef: "mock_txn_i3",
    paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS", mockTransactionId: "mock_txn_i3",
    razorpayOrderId: "", razorpayPaymentId: "", razorpaySignature: "",
    failureReason: "", updatedAt: pastDate(50),
  });
  await assertSucceeds(retrySuccessBatch.commit());
});

test("Customer direct 5-document Material checkout and 3-document Quotation checkout stay well under Firestore rule expression limits", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(CUSTOMER_UID).set({
      uid: CUSTOMER_UID, fullName: "Harsh Customer", email: "ubaleharsh675@gmail.com",
      role: "CUSTOMER", accessStatus: "APPROVED", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    await db.collection("materials").doc("mat_5doc").set({
      supplierUid: SUPPLIER_UID, supplierName: "Dave Supplies", supplierLocation: "Pune",
      category: "STEEL", productName: "TMT Bar 12mm", price: 500, unit: "bar",
      stockQuantity: 100, available: true, specifications: "Fe550D",
      createdAt: pastDate(9000), updatedAt: pastDate(9000),
    });
    await db.collection("quotations").doc("quote_3doc").set({
      requestId: "req_3doc", projectId: "proj_3doc", projectName: "Villa Alpha",
      customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
      providerUid: DESIGNER_UID, providerName: "Bob Architect",
      providerType: "DESIGNER", quotedPrice: 5000,
      description: "Concept design", validityDate: "30 Days",
      status: "ACCEPTED", participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(9000), updatedAt: pastDate(9000),
    });
    await db.collection("pending_checkouts").doc("ord_mat_5doc").set({
      checkoutType: "MATERIAL", orderId: "ord_mat_5doc", orderNumber: "SB-MAT-5D",
      customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
      payeeUid: SUPPLIER_UID, payeeName: "Dave Supplies",
      totalAmount: 5900, liveApiBacked: false, status: "PENDING",
      participantUids: [CUSTOMER_UID, SUPPLIER_UID],
      createdAt: pastDate(5000), updatedAt: pastDate(5000),
    });
    await db.collection("pending_checkouts").doc("ord_quote_3doc").set({
      checkoutType: "QUOTATION", orderId: "ord_quote_3doc", orderNumber: "SB-QT-3D",
      customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
      payeeUid: DESIGNER_UID, payeeName: "Bob Architect",
      quotationId: "quote_3doc", projectId: "proj_3doc", projectName: "Villa Alpha",
      totalAmount: 5000, liveApiBacked: false, status: "PENDING",
      participantUids: [CUSTOMER_UID, DESIGNER_UID],
      createdAt: pastDate(5000), updatedAt: pastDate(5000),
    });
  });

  const custDb = testEnv.authenticatedContext(CUSTOMER_UID).firestore();

  // 5-document Material Order atomic transaction
  const mat5Batch = custDb.batch();
  mat5Batch.set(custDb.collection("payments").doc("ord_mat_5doc"), {
    customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
    providerUid: SUPPLIER_UID, providerName: "Dave Supplies",
    projectId: "DIRECT_MATERIAL_ORDER", quotationId: "DIRECT_MATERIAL_ORDER",
    description: "Material Order SB-MAT-5D", amount: 5900,
    paymentMethod: "MOCK_DEMO", orderId: "ord_mat_5doc",
    transactionRef: "mock_txn_mat5", mockTransactionId: "mock_txn_mat5",
    paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS",
    signatureVerified: false, verificationSource: "MOCK_DEMO_IN_APP",
    status: "SUCCESS", participantUids: [CUSTOMER_UID, SUPPLIER_UID],
    createdAt: pastDate(200), updatedAt: pastDate(200),
  });
  mat5Batch.set(custDb.collection("material_orders").doc("ord_mat_5doc"), {
    orderNumber: "SB-MAT-5D", customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
    supplierUid: SUPPLIER_UID, supplierName: "Dave Supplies",
    deliveryAddress: "Baner Road, Pune",
    items: [{ materialId: "mat_5doc", productName: "TMT Bar 12mm", category: "STEEL", unit: "bar", unitPrice: 500, quantity: 10, lineTotal: 5000 }],
    subtotal: 5000, deliveryCharge: 0, gstAmount: 900, totalAmount: 5900,
    paymentId: "ord_mat_5doc", transactionRef: "mock_txn_mat5",
    paymentMode: "MOCK", mockTransactionId: "mock_txn_mat5",
    paymentStatus: "SIMULATED_SUCCESS", orderStatus: "PAYMENT_CONFIRMED",
    statusHistory: [{ status: "PAYMENT_CONFIRMED", title: "Confirmed", remarks: "Paid", updatedByUid: CUSTOMER_UID, updatedByName: "Harsh Customer", timestampEpochMs: Date.now() - 1000 }],
    participantUids: [CUSTOMER_UID, SUPPLIER_UID],
    createdAt: pastDate(200), updatedAt: pastDate(200),
  });
  mat5Batch.set(custDb.collection("settlements").doc("ord_mat_5doc"), {
    supplierUid: SUPPLIER_UID, supplierName: "Dave Supplies",
    orderId: "ord_mat_5doc", paymentId: "ord_mat_5doc", razorpayPaymentId: "",
    orderAmount: 5900, platformCommission: 295, supplierPayableAmount: 5605,
    settlementStatus: "PENDING", settlementDate: "", settlementReferenceId: "",
    createdAt: pastDate(200), updatedAt: pastDate(200),
  });
  mat5Batch.update(custDb.collection("materials").doc("mat_5doc"), {
    stockQuantity: 90, available: true, updatedAt: pastDate(200),
  });
  mat5Batch.update(custDb.collection("pending_checkouts").doc("ord_mat_5doc"), {
    status: "PAID", transactionRef: "mock_txn_mat5",
    paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS", mockTransactionId: "mock_txn_mat5",
    failureReason: "", updatedAt: pastDate(200),
  });
  await assertSucceeds(mat5Batch.commit());

  // 3-document Quotation atomic transaction
  const quote3Batch = custDb.batch();
  quote3Batch.set(custDb.collection("payments").doc("ord_quote_3doc"), {
    customerUid: CUSTOMER_UID, customerName: "Harsh Customer",
    providerUid: DESIGNER_UID, providerName: "Bob Architect",
    projectId: "proj_3doc", quotationId: "quote_3doc",
    description: "Quotation Design Fee", amount: 5000,
    paymentMethod: "MOCK_DEMO", orderId: "ord_quote_3doc",
    transactionRef: "mock_txn_q3", mockTransactionId: "mock_txn_q3",
    paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS",
    signatureVerified: false, verificationSource: "MOCK_DEMO_IN_APP",
    status: "SUCCESS", participantUids: [CUSTOMER_UID, DESIGNER_UID],
    createdAt: pastDate(150), updatedAt: pastDate(150),
  });
  quote3Batch.update(custDb.collection("quotations").doc("quote_3doc"), {
    status: "PAID", paidAmount: 5000, paidInstallmentsCount: 0,
    paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS", mockTransactionId: "mock_txn_q3",
    updatedAt: pastDate(150),
  });
  quote3Batch.update(custDb.collection("pending_checkouts").doc("ord_quote_3doc"), {
    status: "PAID", transactionRef: "mock_txn_q3",
    paymentMode: "MOCK", paymentStatus: "SIMULATED_SUCCESS", mockTransactionId: "mock_txn_q3",
    failureReason: "", updatedAt: pastDate(150),
  });
  await assertSucceeds(quote3Batch.commit());
});

test("Approved Contractor and Designer can update assigned project progress & timeline, while pending/non-participants are denied", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(CUSTOMER_UID).set({
      uid: CUSTOMER_UID, fullName: "Alice Homeowner", email: "alice@example.com",
      role: "CUSTOMER", accessStatus: "APPROVED", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(CONTRACTOR_UID).set({
      uid: CONTRACTOR_UID, fullName: "Charlie Builder", email: "charlie@example.com",
      role: "CONTRACTOR", accessStatus: "APPROVED", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(DESIGNER_UID).set({
      uid: DESIGNER_UID, fullName: "Bob Architect", email: "bob@example.com",
      role: "DESIGNER", accessStatus: "APPROVED", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(OTHER_UID).set({
      uid: OTHER_UID, fullName: "Eve Pending", email: "eve@example.com",
      role: "CONTRACTOR", accessStatus: "PENDING", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    // Seed a project where contractor is selectedContractorUid (even if participantUids was legacy or matched)
    await db.collection("projects").doc("proj_site_1").set({
      customerUid: CUSTOMER_UID, customerName: "Alice Homeowner", name: "Emerald Heights",
      location: "Pune", plotArea: 2600, areaUnit: "SQ_FT", propertyType: "VILLA", floors: 2,
      budget: 8500000, status: "CONSTRUCTION_STARTED", progressPercent: 25,
      selectedContractorUid: CONTRACTOR_UID, selectedContractorName: "Charlie Builder",
      selectedDesignerUid: DESIGNER_UID, selectedDesignerName: "Bob Architect",
      participantUids: [CUSTOMER_UID, CONTRACTOR_UID, DESIGNER_UID],
      createdAt: pastDate(8000), updatedAt: pastDate(8000),
    });
  });

  const conDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();
  const desDb = testEnv.authenticatedContext(DESIGNER_UID).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();

  // Approved contractor updates progress + writes timeline event
  const conBatch = conDb.batch();
  conBatch.update(conDb.collection("projects").doc("proj_site_1"), {
    status: "IN_PROGRESS",
    progressPercent: 55,
    updatedAt: pastDate(300),
  });
  conBatch.set(conDb.collection("projects").doc("proj_site_1").collection("timeline").doc("tl_con_1"), {
    projectId: "proj_site_1",
    title: "First Floor Slab Cast",
    description: "M25 grade concrete poured cleanly.",
    actorUid: CONTRACTOR_UID,
    actorName: "Charlie Builder",
    actorRole: "CONTRACTOR",
    participantUids: [CUSTOMER_UID, CONTRACTOR_UID, DESIGNER_UID],
    createdAt: pastDate(300),
  });
  await assertSucceeds(conBatch.commit());

  // Approved designer updates progress + writes timeline event
  const desBatch = desDb.batch();
  desBatch.update(desDb.collection("projects").doc("proj_site_1"), {
    status: "DESIGN_APPROVED",
    progressPercent: 60,
    updatedAt: pastDate(200),
  });
  desBatch.set(desDb.collection("projects").doc("proj_site_1").collection("timeline").doc("tl_des_1"), {
    projectId: "proj_site_1",
    title: "Working Elevations Finalized",
    description: "Elevation sheet v2 issued.",
    actorUid: DESIGNER_UID,
    actorName: "Bob Architect",
    actorRole: "DESIGNER",
    participantUids: [CUSTOMER_UID, CONTRACTOR_UID, DESIGNER_UID],
    createdAt: pastDate(200),
  });
  await assertSucceeds(desBatch.commit());

  // Non-participant / pending account is denied progress & timeline writes
  await assertFails(
    otherDb.collection("projects").doc("proj_site_1").update({
      status: "IN_PROGRESS", progressPercent: 99, updatedAt: pastDate(100),
    })
  );
  await assertFails(
    otherDb.collection("projects").doc("proj_site_1").collection("timeline").doc("tl_bad").set({
      projectId: "proj_site_1", title: "Fake Event", description: "",
      actorUid: OTHER_UID, actorName: "Eve", actorRole: "CONTRACTOR",
      participantUids: [OTHER_UID], createdAt: pastDate(100),
    })
  );
});

test("Supplier material product image URL & storage path validation, Spark fallback data URL, and portfolio edits", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(CUSTOMER_UID).set({
      uid: CUSTOMER_UID, fullName: "Alice Homeowner", email: "alice@example.com",
      role: "CUSTOMER", accessStatus: "APPROVED", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(SUPPLIER_UID).set({
      uid: SUPPLIER_UID, fullName: "Dave Supplies", email: "dave@example.com",
      role: "SUPPLIER", accessStatus: "APPROVED", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
    await db.collection("users").doc(CONTRACTOR_UID).set({
      uid: CONTRACTOR_UID, fullName: "Charlie Builder", email: "charlie@example.com",
      role: "CONTRACTOR", accessStatus: "APPROVED", createdAt: pastDate(10000), updatedAt: pastDate(10000),
    });
  });

  const supDb = testEnv.authenticatedContext(SUPPLIER_UID).firestore();
  const custDb = testEnv.authenticatedContext(CUSTOMER_UID).firestore();
  const conDb = testEnv.authenticatedContext(CONTRACTOR_UID).firestore();

  // Non-image data URL or plain HTTP URL in material imageUrl MUST be denied
  await assertFails(
    supDb.collection("materials").doc("mat_img_bad").set({
      supplierUid: SUPPLIER_UID, supplierName: "Dave Supplies", supplierLocation: "Pune",
      category: "CEMENT", productName: "Cement Bags", price: 420, unit: "per bag",
      stockQuantity: 10, available: true,
      imageUrl: "data:text/html;base64,PHNjcmlwdD4=",
      imageStoragePath: "",
      createdAt: pastDate(500), updatedAt: pastDate(500),
    })
  );
  await assertFails(
    supDb.collection("materials").doc("mat_img_http").set({
      supplierUid: SUPPLIER_UID, supplierName: "Dave Supplies", supplierLocation: "Pune",
      category: "CEMENT", productName: "Cement Bags", price: 420, unit: "per bag",
      stockQuantity: 10, available: true,
      imageUrl: "http://insecure.example.com/cement.jpg",
      imageStoragePath: "",
      createdAt: pastDate(500), updatedAt: pastDate(500),
    })
  );
  await assertFails(
    supDb.collection("materials").doc("mat_img_huge").set({
      supplierUid: SUPPLIER_UID, supplierName: "Dave Supplies", supplierLocation: "Pune",
      category: "CEMENT", productName: "Cement Bags", price: 420, unit: "per bag",
      stockQuantity: 10, available: true,
      imageUrl: "data:image/jpeg;base64," + "A".repeat(140005),
      imageStoragePath: "",
      createdAt: pastDate(500), updatedAt: pastDate(500),
    })
  );

  // Bounded compressed JPEG data URL (Spark Storage fallback) SUCCEEDS for owning supplier
  await assertSucceeds(
    supDb.collection("materials").doc("mat_img_dataurl").set({
      supplierUid: SUPPLIER_UID, supplierName: "Dave Supplies", supplierLocation: "Pune",
      category: "CEMENT", productName: "Cement Bags", price: 420, unit: "per bag",
      stockQuantity: 10, available: true,
      imageUrl: "data:image/jpeg;base64,/9j/4AAQSkZJRg==",
      imageStoragePath: "",
      createdAt: pastDate(500), updatedAt: pastDate(500),
    })
  );

  // Mismatched storage path MUST be denied
  await assertFails(
    supDb.collection("materials").doc("mat_img_badpath").set({
      supplierUid: SUPPLIER_UID, supplierName: "Dave Supplies", supplierLocation: "Pune",
      category: "CEMENT", productName: "Cement Bags", price: 420, unit: "per bag",
      stockQuantity: 10, available: true,
      imageUrl: "https://firebasestorage.googleapis.com/v0/b/demo/o/photo.jpg",
      imageStoragePath: `materials/someone_else/mat_img_badpath/photo.jpg`,
      createdAt: pastDate(500), updatedAt: pastDate(500),
    })
  );

  // Valid HTTPS Storage URL and supplier-scoped Storage path SUCCEEDS
  await assertSucceeds(
    supDb.collection("materials").doc("mat_img_ok").set({
      supplierUid: SUPPLIER_UID, supplierName: "Dave Supplies", supplierLocation: "Pune",
      category: "TILES", productName: "Italian Marble Tile", price: 180, unit: "per sq ft",
      stockQuantity: 5, available: true, specifications: "Gloss finish",
      imageUrl: `https://firebasestorage.googleapis.com/v0/b/gen-lang-client.firebasestorage.app/o/materials%2F${SUPPLIER_UID}%2Fmat_img_ok%2Fp.jpg?alt=media`,
      imageStoragePath: `materials/${SUPPLIER_UID}/mat_img_ok/p.jpg`,
      createdAt: pastDate(500), updatedAt: pastDate(500),
    })
  );

  // Customer can read published materials & images, cannot modify imageUrl or product fields
  await assertSucceeds(custDb.collection("materials").doc("mat_img_ok").get());
  await assertFails(
    custDb.collection("materials").doc("mat_img_ok").update({
      imageUrl: "https://evil.example.com/hack.jpg", updatedAt: pastDate(200),
    })
  );

  // Stock depletion to 0 sets available: false cleanly inside valid checkout batch
  await assertSucceeds(
    custDb.collection("materials").doc("mat_img_ok").update({
      stockQuantity: 0, available: false, updatedAt: pastDate(150),
    })
  );

  // Contractor creates and updates own portfolio project, customer cannot edit/delete
  await assertSucceeds(
    conDb.collection("portfolio_projects").doc("port_edit_1").set({
      providerUid: CONTRACTOR_UID, providerType: "CONTRACTOR",
      projectName: "Horizon Villa", location: "Wakad, Pune",
      description: "Initial build complete.", completionDate: "Jan 2026",
      projectType: "Residential Villa", images: [],
      createdAt: pastDate(500), updatedAt: pastDate(500),
    })
  );
  await assertSucceeds(
    conDb.collection("portfolio_projects").doc("port_edit_1").update({
      description: "Updated turnkey execution details with solar roof.",
      updatedAt: pastDate(200),
    })
  );
  await assertFails(
    custDb.collection("portfolio_projects").doc("port_edit_1").update({
      description: "Tampered", updatedAt: pastDate(100),
    })
  );
  await assertFails(custDb.collection("portfolio_projects").doc("port_edit_1").delete());
  await assertSucceeds(conDb.collection("portfolio_projects").doc("port_edit_1").delete());
});




