const { test } = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const {
  createServer,
  createFirestoreRestClient,
  resolveMockPaymentsEnabled,
  isTestKey,
  isLiveKey,
  computeCheckoutSignature,
  verifyCheckoutSignature,
  computePaymentLinkSignature,
  verifyPaymentLinkSignature,
  verifyWebhookSignature,
  formatInr,
  SERVER_TIMESTAMP_SENTINEL,
} = require("./server");

function cloneFsPayload(obj) {
  if (obj === SERVER_TIMESTAMP_SENTINEL) return "2026-01-01T00:00:00Z";
  if (Array.isArray(obj)) return obj.map(cloneFsPayload);
  if (obj && typeof obj === "object") {
    const out = {};
    for (const [k, v] of Object.entries(obj)) {
      if (v !== undefined) out[k] = cloneFsPayload(v);
    }
    return out;
  }
  return obj;
}

function createMockFirestoreClient(seedDocs = {}) {
  const docs = new Map(Object.entries(seedDocs).map(([k, v]) => [k, cloneFsPayload(v)]));
  const commits = [];

  return {
    isEnabled: true,
    docs,
    commits,
    async getDoc(relPath) {
      const data = docs.get(relPath);
      if (!data) return { exists: false, id: relPath.split("/").pop() };
      return {
        exists: true,
        id: relPath.split("/").pop(),
        name: `projects/demo/databases/demo/documents/${relPath}`,
        updateTime: "2026-01-01T00:00:00Z",
        data: cloneFsPayload(data),
      };
    },
    async runQuery(collectionId, fieldPath, value) {
      const results = [];
      for (const [k, v] of docs.entries()) {
        if (k.startsWith(`${collectionId}/`) && v[fieldPath] === value) {
          results.push({
            exists: true,
            id: k.split("/").pop(),
            name: `projects/demo/databases/demo/documents/${k}`,
            updateTime: "2026-01-01T00:00:00Z",
            data: cloneFsPayload(v),
          });
        }
      }
      return results;
    },
    makeSetWrite(relPath, payload) {
      return { kind: "set", relPath, payload };
    },
    makePatchWrite(relPath, patchFields) {
      return { kind: "patch", relPath, patchFields };
    },
    async commit(writes) {
      commits.push(writes);
      for (const w of writes) {
        if (w.kind === "set") {
          docs.set(w.relPath, cloneFsPayload(w.payload));
        } else if (w.kind === "patch") {
          const prev = docs.get(w.relPath) || {};
          docs.set(w.relPath, { ...prev, ...cloneFsPayload(w.patchFields) });
        }
      }
      return { writeResults: writes.map(() => ({})) };
    },
  };
}

test("isTestKey strictly accepts rzp_test_* and rejects rzp_live_* and formatInr formats Indian commas", () => {
  assert.equal(isTestKey("rzp_test_12345abc"), true);
  assert.equal(isTestKey("rzp_live_12345abc"), false);
  assert.equal(isLiveKey("rzp_live_12345abc"), true);
  assert.equal(isTestKey(""), false);

  assert.equal(formatInr(5000), "₹5,000");
  assert.equal(formatInr(125000), "₹1,25,000");
  assert.equal(formatInr(5900.5), "₹5,900.50");
});

test("HMAC-SHA256 checkout signature verification succeeds on authentic payload and rejects tampering", () => {
  const secret = "test_secret_xyz";
  const orderId = "order_Test123";
  const paymentId = "pay_Test456";
  const validSig = computeCheckoutSignature(orderId, paymentId, secret);

  assert.equal(
    verifyCheckoutSignature({
      razorpayOrderId: orderId,
      razorpayPaymentId: paymentId,
      razorpaySignature: validSig,
      keySecret: secret,
    }),
    true
  );

  assert.equal(
    verifyCheckoutSignature({
      razorpayOrderId: orderId,
      razorpayPaymentId: "pay_Tampered999",
      razorpaySignature: validSig,
      keySecret: secret,
    }),
    false
  );
});

test("Hosted browser checkout, deep-link callback, atomic Firestore material finalization, and idempotency work end-to-end", async () => {
  const keyId = "rzp_test_smartbuild123";
  const keySecret = "sec_smartbuild_test";
  const webhookSecret = "whsec_smartbuild_test";

  const mockFs = createMockFirestoreClient({
    "materials/mat_cement_1": {
      supplierUid: "sup_1",
      productName: "OPC Cement 53 Grade",
      stockQuantity: 100,
      available: true,
    },
    "pending_checkouts/sb_ord_101": {
      orderId: "sb_ord_101",
      orderNumber: "SB-MAT-101",
      checkoutType: "MATERIAL",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      payeeUid: "sup_1",
      payeeName: "BuildMart Suppliers",
      projectId: "proj_1",
      projectName: "Villa Phase 1",
      deliveryAddress: "MG Road, Pune",
      notes: "Morning delivery",
      lines: [
        {
          materialId: "mat_cement_1",
          productName: "OPC Cement 53 Grade",
          unit: "Bag",
          unitPrice: 400,
          quantity: 10,
          lineTotal: 4000,
        },
      ],
      subtotal: 4000,
      bulkDiscountAmount: 0,
      deliveryCharge: 1000,
      gstAmount: 900,
      totalAmount: 5900,
      razorpayOrderId: "order_RzpMock001",
      status: "PENDING",
    },
  });

  const mockFetch = async (url, options = {}) => {
    if (url.endsWith("/orders") && options.method === "POST") {
      const body = JSON.parse(options.body);
      assert.equal(body.payment_capture, 1);
      return {
        ok: true,
        status: 200,
        text: async () =>
          JSON.stringify({
            id: "order_RzpMock001",
            amount: 590000,
            currency: "INR",
            status: "created",
            receipt: "SB-MAT-101",
          }),
      };
    }
    if (url.endsWith("/orders/order_RzpMock001") && (!options.method || options.method === "GET")) {
      return {
        ok: true,
        status: 200,
        text: async () =>
          JSON.stringify({
            id: "order_RzpMock001",
            amount: 590000,
            currency: "INR",
            status: "created",
            receipt: "SB-MAT-101",
          }),
      };
    }
    if (url.endsWith("/payments/pay_RzpMock001")) {
      return {
        ok: true,
        status: 200,
        text: async () =>
          JSON.stringify({
            id: "pay_RzpMock001",
            order_id: "order_RzpMock001",
            status: "captured",
            amount: 590000,
            method: "upi",
          }),
      };
    }
    if (url.endsWith("/payments/pay_AuthOnly001")) {
      return {
        ok: true,
        status: 200,
        text: async () =>
          JSON.stringify({
            id: "pay_AuthOnly001",
            order_id: "order_RzpMock001",
            status: "authorized",
            amount: 590000,
            method: "card",
          }),
      };
    }
    if (url.endsWith("/orders/order_RzpMock001/payments")) {
      return {
        ok: true,
        status: 200,
        text: async () =>
          JSON.stringify({
            items: [
              {
                id: "pay_RzpMock001",
                order_id: "order_RzpMock001",
                status: "captured",
                amount: 590000,
                method: "upi",
              },
            ],
          }),
      };
    }
    return { ok: false, status: 404, text: async () => JSON.stringify({ error: { description: "Not found" } }) };
  };

  const server = createServer({
    keyId,
    keySecret,
    webhookSecret,
    fetchImpl: mockFetch,
    firestoreClient: mockFs,
    verifyIdTokenImpl: async (token) => {
      if (token === "token_cust_1") return { uid: "cust_uid_1", email: "cust@example.com" };
      if (token === "token_other_user") return { uid: "other_uid_9", email: "other@example.com" };
      throw new Error("Invalid token");
    },
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    // 1. Unauthenticated /api/razorpay/orders is rejected when Firestore Admin is active
    const unauthOrderRes = await fetch(`${baseUrl}/api/razorpay/orders`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ amountPaise: 590000, orderId: "sb_ord_101" }),
    });
    assert.equal(unauthOrderRes.status, 401);

    // 2. Authenticated order creation returns checkoutUrl + payment_capture=1
    const orderRes = await fetch(`${baseUrl}/api/razorpay/orders`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: "Bearer token_cust_1",
      },
      body: JSON.stringify({ amountPaise: 590000, orderId: "sb_ord_101", receipt: "SB-MAT-101" }),
    });
    assert.equal(orderRes.status, 200);
    const orderData = await orderRes.json();
    assert.equal(orderData.razorpayOrderId, "order_RzpMock001");
    assert.ok(orderData.checkoutUrl.includes("/checkout?razorpayOrderId=order_RzpMock001"));

    // 3. Hosted browser checkout page renders Razorpay Standard Checkout HTML with Indian INR formatting
    const checkoutRes = await fetch(
      `${baseUrl}/checkout?razorpayOrderId=order_RzpMock001&smartBuildOrderId=sb_ord_101&orderNumber=SB-MAT-101&payeeName=BuildMart`
    );
    assert.equal(checkoutRes.status, 200);
    const checkoutHtml = await checkoutRes.text();
    assert.ok(checkoutHtml.includes("https://checkout.razorpay.com/v1/checkout.js"));
    assert.ok(checkoutHtml.includes("order_RzpMock001"));
    assert.ok(checkoutHtml.includes("₹5,900"));
    assert.ok(checkoutHtml.includes("smartbuild://payment-callback?"));

    // 4. POST /checkout/callback redirects cleanly to smartbuild://payment-callback
    const cbSig = computeCheckoutSignature("order_RzpMock001", "pay_RzpMock001", keySecret);
    const cbRes = await fetch(`${baseUrl}/checkout/callback?smartbuild_order_id=sb_ord_101`, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({
        razorpay_payment_id: "pay_RzpMock001",
        razorpay_order_id: "order_RzpMock001",
        razorpay_signature: cbSig,
      }).toString(),
    });
    assert.equal(cbRes.status, 200);
    const cbHtml = await cbRes.text();
    assert.ok(cbHtml.includes("smartbuild://payment-callback?"));
    assert.ok(cbHtml.includes("pay_RzpMock001"));
    assert.ok(cbHtml.includes("sb_ord_101"));

    // 5. Reject invalid signature
    const badVerify = await fetch(`${baseUrl}/api/razorpay/verify`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: "Bearer token_cust_1",
      },
      body: JSON.stringify({
        razorpayOrderId: "order_RzpMock001",
        razorpayPaymentId: "pay_RzpMock001",
        razorpaySignature: "deadbeef".repeat(8),
        smartBuildOrderId: "sb_ord_101",
        expectedAmountPaise: 590000,
      }),
    });
    assert.equal(badVerify.status, 400);
    assert.equal(mockFs.docs.get("pending_checkouts/sb_ord_101").status, "FAILED");

    // 6. Uncaptured 'authorized' payment MUST NOT be marked SUCCESS
    const authSig = computeCheckoutSignature("order_RzpMock001", "pay_AuthOnly001", keySecret);
    const authOnlyRes = await fetch(`${baseUrl}/api/razorpay/verify`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: "Bearer token_cust_1",
      },
      body: JSON.stringify({
        razorpayOrderId: "order_RzpMock001",
        razorpayPaymentId: "pay_AuthOnly001",
        razorpaySignature: authSig,
        smartBuildOrderId: "sb_ord_101",
        expectedAmountPaise: 590000,
      }),
    });
    assert.equal(authOnlyRes.status, 200);
    const authOnlyData = await authOnlyRes.json();
    assert.equal(authOnlyData.verified, false);
    assert.equal(authOnlyData.status, "AUTHORIZED");
    assert.equal(mockFs.docs.get("material_orders/sb_ord_101"), undefined);

    // 7. Reject wrong user UID attempting to verify someone else's checkout
    const wrongUserRes = await fetch(`${baseUrl}/api/razorpay/verify`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: "Bearer token_other_user",
      },
      body: JSON.stringify({
        razorpayOrderId: "order_RzpMock001",
        razorpayPaymentId: "pay_RzpMock001",
        razorpaySignature: cbSig,
        smartBuildOrderId: "sb_ord_101",
        expectedAmountPaise: 590000,
      }),
    });
    assert.equal(wrongUserRes.status, 403);

    // 8. Verify valid HMAC signature + API capture atomically finalizes Firestore
    const okVerify = await fetch(`${baseUrl}/api/razorpay/verify`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: "Bearer token_cust_1",
      },
      body: JSON.stringify({
        razorpayOrderId: "order_RzpMock001",
        razorpayPaymentId: "pay_RzpMock001",
        razorpaySignature: cbSig,
        smartBuildOrderId: "sb_ord_101",
        expectedAmountPaise: 590000,
      }),
    });
    assert.equal(okVerify.status, 200);
    const okData = await okVerify.json();
    assert.equal(okData.verified, true);
    assert.equal(okData.signatureVerified, true);
    assert.equal(okData.status, "SUCCESS");
    assert.equal(okData.firestoreUpdated, true);
    assert.equal(okData.alreadyRecovered, false);

    assert.equal(mockFs.docs.get("payments/sb_ord_101").status, "SUCCESS");
    assert.equal(mockFs.docs.get("payments/sb_ord_101").signatureVerified, true);
    assert.equal(mockFs.docs.get("material_orders/sb_ord_101").orderStatus, "PAYMENT_CONFIRMED");
    assert.equal(mockFs.docs.get("settlements/sb_ord_101").settlementStatus, "PENDING");
    assert.equal(mockFs.docs.get("materials/mat_cement_1").stockQuantity, 90);
    assert.equal(mockFs.docs.get("pending_checkouts/sb_ord_101").status, "PAID");

    // 9. Duplicate verification is strictly idempotent (stock NOT decremented again)
    const dupVerify = await fetch(`${baseUrl}/api/razorpay/verify`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: "Bearer token_cust_1",
      },
      body: JSON.stringify({
        razorpayOrderId: "order_RzpMock001",
        razorpayPaymentId: "pay_RzpMock001",
        razorpaySignature: cbSig,
        smartBuildOrderId: "sb_ord_101",
        expectedAmountPaise: 590000,
      }),
    });
    assert.equal(dupVerify.status, 200);
    const dupData = await dupVerify.json();
    assert.equal(dupData.verified, true);
    assert.equal(dupData.alreadyRecovered, true);
    assert.equal(mockFs.docs.get("materials/mat_cement_1").stockQuantity, 90);

    // 10. Webhook signature & recording
    const webhookPayload = JSON.stringify({
      event: "payment.captured",
      payload: { payment: { entity: { id: "pay_Webhook002", order_id: "order_Webhook002", amount: 150000, method: "card" } } },
    });
    const whSig = crypto.createHmac("sha256", webhookSecret).update(webhookPayload).digest("hex");
    assert.equal(verifyWebhookSignature(webhookPayload, whSig, webhookSecret), true);

    const whRes = await fetch(`${baseUrl}/api/razorpay/webhook`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-razorpay-signature": whSig,
      },
      body: webhookPayload,
    });
    assert.equal(whRes.status, 200);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});

test("GET /health reports running status, port 8787, Test Mode flag, and never leaks secrets", async () => {
  const secretValue = "rzp_secret_should_never_leak_999";
  const server = createServer({
    keyId: "rzp_test_health123",
    keySecret: secretValue,
    webhookSecret: "whsec_never_leak",
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;
  try {
    const res = await fetch(`${baseUrl}/health`);
    assert.equal(res.status, 200);
    assert.ok((res.headers.get("content-type") || "").includes("application/json"));
    assert.equal(res.headers.get("x-content-type-options"), "nosniff");
    const rawText = await res.text();
    assert.equal(rawText.includes(secretValue), false);
    assert.equal(rawText.includes("whsec_never_leak"), false);
    const body = JSON.parse(rawText);
    assert.equal(body.ok, true);
    assert.equal(body.status, "RUNNING");
    assert.equal(body.razorpayTestMode, true);
    assert.equal(body.mode, "TEST");
    const envPort =
      (process.env.PORT && process.env.PORT !== process.env.NGINX_PORT ? process.env.PORT : "") ||
      process.env.RAZORPAY_BACKEND_PORT ||
      process.env.BACKEND_PORT;
    const expectedPort = parseInt(envPort || "8787", 10);
    assert.equal(body.port, expectedPort);
    assert.equal(body.host, "0.0.0.0");
    assert.equal(body.plan, "FREE_SELF_HOSTED");
    assert.equal(body.keyConfigured, true);

    const trailingRes = await fetch(`${baseUrl}/health/`);
    assert.equal(trailingRes.status, 200);
    assert.ok((trailingRes.headers.get("content-type") || "").includes("application/json"));
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});

test("Rejects rzp_live_* credentials on /health, /api/razorpay/orders, and /checkout", async () => {
  const server = createServer({
    keyId: "rzp_live_forbidden999",
    keySecret: "sec_live_forbidden",
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;
  try {
    const healthRes = await fetch(`${baseUrl}/health`);
    assert.equal(healthRes.status, 200);
    const healthBody = await healthRes.json();
    assert.equal(healthBody.ok, false);
    assert.equal(healthBody.status, "LIVE_BLOCKED");
    assert.equal(healthBody.razorpayTestMode, false);
    assert.equal(healthBody.mode, "LIVE_BLOCKED");

    const orderRes = await fetch(`${baseUrl}/api/razorpay/orders`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ amountPaise: 10000, orderId: "live_attempt" }),
    });
    assert.equal(orderRes.status, 403);

    const checkoutRes = await fetch(`${baseUrl}/checkout?razorpayOrderId=order_Any123`);
    assert.equal(checkoutRes.status, 403);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});

test("POST /api/payments/mock-success works without Razorpay credentials, enforces authoritative amount, saves MOCK/SIMULATED_SUCCESS, and prevents duplicates", async () => {
  const mockFs = createMockFirestoreClient({
    "materials/mat_steel_1": {
      supplierUid: "sup_1",
      productName: "TMT Steel Bar",
      stockQuantity: 50,
      available: true,
    },
    "pending_checkouts/mock_mat_ord_1": {
      orderId: "mock_mat_ord_1",
      orderNumber: "SB-MAT-901",
      checkoutType: "MATERIAL",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      payeeUid: "sup_1",
      payeeName: "SteelMart Suppliers",
      projectId: "proj_1",
      projectName: "Skyline Villa",
      deliveryAddress: "MG Road, Pune",
      lines: [
        {
          materialId: "mat_steel_1",
          productName: "TMT Steel Bar",
          unit: "Ton",
          unitPrice: 60000,
          quantity: 2,
          lineTotal: 120000,
        },
      ],
      subtotal: 120000,
      bulkDiscountAmount: 0,
      deliveryCharge: 1500,
      gstAmount: 21600,
      totalAmount: 143100,
      status: "PENDING",
    },
    "quotations/quote_mock_1": {
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      providerUid: "con_1",
      providerName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Skyline Villa",
      quotedPrice: 250000,
      installmentCount: 1,
      paidAmount: 0,
      paidInstallmentsCount: 0,
      status: "ACCEPTED",
    },
    "installment_plans/quote_inst_mock_1": {
      quotationId: "quote_inst_mock_1",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      contractorUid: "con_1",
      contractorName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Skyline Villa",
      totalAmount: 300000,
      paidAmount: 0,
      paidInstallmentsCount: 0,
      installments: [
        { index: 1, title: "Foundation", amount: 100000, status: "UNPAID" },
        { index: 2, title: "Structure", amount: 120000, status: "UNPAID" },
        { index: 3, title: "Finishing", amount: 80000, status: "UNPAID" },
      ],
    },
    "quotations/quote_inst_mock_1": {
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      providerUid: "con_1",
      providerName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Skyline Villa",
      quotedPrice: 300000,
      installmentCount: 3,
      paidAmount: 0,
      paidInstallmentsCount: 0,
      status: "ACCEPTED",
    },
  });

  // Ensure server operates with NO Razorpay keys and NO network calls
  let networkFetchCalled = false;
  const server = createServer({
    keyId: "",
    keySecret: "",
    mockPaymentsEnabled: true,
    allowUnauthMockInDev: true,
    firestoreClient: mockFs,
    fetchImpl: async () => {
      networkFetchCalled = true;
      throw new Error("Razorpay/external network must never be called in mock mode");
    },
    verifyIdTokenImpl: async (token) => {
      if (token === "token_cust_1") return { uid: "cust_uid_1", email: "cust@example.com" };
      if (token === "token_other") return { uid: "other_uid_9", email: "other@example.com" };
      throw new Error("Invalid token");
    },
  });

  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    // 1. /health reports mockPaymentsEnabled: true even when Razorpay keys are unconfigured
    const healthRes = await fetch(`${baseUrl}/health`);
    const healthData = await healthRes.json();
    assert.equal(healthData.ok, true);
    assert.equal(healthData.mockPaymentsEnabled, true);
    assert.equal(healthData.keyConfigured, false);

    // 2. Reject invalid / nonexistent orderId
    const badIdRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ orderId: "../bad/id" }),
    });
    assert.equal(badIdRes.status, 400);

    const missingOrderRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ orderId: "does_not_exist_99" }),
    });
    assert.equal(missingOrderRes.status, 404);

    // 3. Wrong owner token blocked with 403
    const wrongOwnerRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: "Bearer token_other",
      },
      body: JSON.stringify({ orderId: "mock_mat_ord_1" }),
    });
    assert.equal(wrongOwnerRes.status, 403);

    // 4. Material checkout mock payment ignores tampered client amount, updates Firestore atomically
    const matRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: "Bearer token_cust_1",
      },
      body: JSON.stringify({ orderId: "mock_mat_ord_1", amount: 1 }),
    });
    assert.equal(matRes.status, 200);
    const matData = await matRes.json();
    assert.equal(matData.success, true);
    assert.equal(matData.verified, true);
    assert.equal(matData.amountInr, 143100);
    assert.equal(matData.paymentMode, "MOCK");
    assert.equal(matData.paymentStatus, "SIMULATED_SUCCESS");
    assert.equal(matData.firestoreUpdated, true);
    assert.equal(matData.alreadyProcessed, false);
    assert.equal(matData.duplicatePrevented, false);
    assert.match(matData.mockTransactionId, /^mock_txn_\d+_[a-f0-9]+$/);

    const payDoc = mockFs.docs.get("payments/mock_mat_ord_1");
    assert.equal(payDoc.status, "SUCCESS");
    assert.equal(payDoc.paymentMode, "MOCK");
    assert.equal(payDoc.paymentStatus, "SIMULATED_SUCCESS");
    assert.equal(payDoc.mockTransactionId, matData.mockTransactionId);
    assert.equal(payDoc.amount, 143100);

    const orderDoc = mockFs.docs.get("material_orders/mock_mat_ord_1");
    assert.equal(orderDoc.orderStatus, "PAYMENT_CONFIRMED");
    assert.equal(orderDoc.paymentMode, "MOCK");
    assert.equal(orderDoc.paymentStatus, "SIMULATED_SUCCESS");
    assert.equal(orderDoc.mockTransactionId, matData.mockTransactionId);
    assert.equal(mockFs.docs.get("materials/mat_steel_1").stockQuantity, 48);
    assert.equal(mockFs.docs.get("pending_checkouts/mock_mat_ord_1").status, "PAID");
    assert.equal(mockFs.docs.get("settlements/mock_mat_ord_1").settlementStatus, "PENDING");

    // 5. Duplicate mock-success prevents double processing (same txn ID, stock NOT re-decremented)
    const dupRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ orderId: "mock_mat_ord_1" }),
    });
    assert.equal(dupRes.status, 200);
    const dupData = await dupRes.json();
    assert.equal(dupData.alreadyProcessed, true);
    assert.equal(dupData.duplicatePrevented, true);
    assert.equal(dupData.mockTransactionId, matData.mockTransactionId);
    assert.equal(dupData.paymentMode, "MOCK");
    assert.equal(dupData.paymentStatus, "SIMULATED_SUCCESS");
    assert.equal(mockFs.docs.get("materials/mat_steel_1").stockQuantity, 48);

    // 6. GET /api/payments/status refreshes payment & order details
    const statusRes = await fetch(`${baseUrl}/api/payments/status?orderId=mock_mat_ord_1`);
    assert.equal(statusRes.status, 200);
    const statusData = await statusRes.json();
    assert.equal(statusData.success, true);
    assert.equal(statusData.paymentMode, "MOCK");
    assert.equal(statusData.paymentStatus, "SIMULATED_SUCCESS");
    assert.equal(statusData.orderStatus, "PAYMENT_CONFIRMED");
    assert.equal(statusData.mockTransactionId, matData.mockTransactionId);
    assert.equal(statusData.amountInr, 143100);

    // 7. Quotation fallback works by quotation ID directly
    const qRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ orderId: "quote_mock_1" }),
    });
    assert.equal(qRes.status, 200);
    const qData = await qRes.json();
    assert.equal(qData.amountInr, 250000);
    assert.equal(qData.paymentMode, "MOCK");
    assert.equal(qData.paymentStatus, "SIMULATED_SUCCESS");
    assert.equal(mockFs.docs.get("quotations/quote_mock_1").status, "PAID");
    assert.equal(mockFs.docs.get("quotations/quote_mock_1").paymentStatus, "SIMULATED_SUCCESS");

    // 8. Installment checkout enforces sequential order, creates notifications, and preserves MOCK metadata on duplicate retry
    mockFs.docs.set("pending_checkouts/chk_inst_2_early", {
      orderId: "chk_inst_2_early",
      orderNumber: "SB-INST-2",
      checkoutType: "INSTALLMENT",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      payeeUid: "con_1",
      payeeName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Skyline Villa",
      quotationId: "quote_inst_mock_1",
      installmentPlanId: "quote_inst_mock_1",
      installmentIndex: 2,
      totalAmount: 120000,
      status: "PENDING",
    });
    const earlyInstRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ orderId: "chk_inst_2_early", installmentIndex: 2 }),
    });
    assert.equal(earlyInstRes.status, 400);

    const mismatchInstRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ orderId: "chk_inst_2_early", installmentIndex: 1 }),
    });
    assert.equal(mismatchInstRes.status, 400);
    const mismatchData = await mismatchInstRes.json();
    assert.equal(mismatchData.status, "INSTALLMENT_MISMATCH");

    mockFs.docs.set("pending_checkouts/chk_inst_1", {
      orderId: "chk_inst_1",
      orderNumber: "SB-INST-1",
      checkoutType: "INSTALLMENT",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      payeeUid: "con_1",
      payeeName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Skyline Villa",
      quotationId: "quote_inst_mock_1",
      installmentPlanId: "quote_inst_mock_1",
      installmentIndex: 1,
      totalAmount: 1, // Ignored: backend reads authoritative 100000 from installment_plans
      status: "PENDING",
    });

    const instRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ orderId: "chk_inst_1", installmentIndex: 1 }),
    });
    assert.equal(instRes.status, 200);
    const instData = await instRes.json();
    assert.equal(instData.amountInr, 100000);
    assert.equal(instData.paymentMode, "MOCK");
    assert.equal(instData.paymentStatus, "SIMULATED_SUCCESS");
    assert.equal(mockFs.docs.get("installment_plans/quote_inst_mock_1").paidInstallmentsCount, 1);
    assert.equal(mockFs.docs.get("installment_plans/quote_inst_mock_1").paymentMode, "MOCK");
    assert.equal(mockFs.docs.get("installment_plans/quote_inst_mock_1").paymentStatus, "SIMULATED_SUCCESS");
    assert.equal(mockFs.docs.get("quotations/quote_inst_mock_1").status, "ACCEPTED");
    assert.equal(mockFs.docs.get("payments/chk_inst_1").amount, 100000);

    const instNotifications = Array.from(mockFs.docs.entries()).filter(
      ([k, v]) => k.startsWith("notifications/notif_i") && v.targetId === "chk_inst_1"
    );
    assert.equal(instNotifications.length, 2);

    // Retry same paid installment with a new checkout session -> duplicate prevented, preserves MOCK/txId
    mockFs.docs.set("pending_checkouts/chk_inst_1_retry", {
      orderId: "chk_inst_1_retry",
      orderNumber: "SB-INST-1",
      checkoutType: "INSTALLMENT",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      payeeUid: "con_1",
      payeeName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Skyline Villa",
      quotationId: "quote_inst_mock_1",
      installmentPlanId: "quote_inst_mock_1",
      installmentIndex: 1,
      totalAmount: 100000,
      status: "PENDING",
    });
    const instDupRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ orderId: "chk_inst_1_retry", installmentIndex: 1 }),
    });
    assert.equal(instDupRes.status, 200);
    const instDupData = await instDupRes.json();
    assert.equal(instDupData.alreadyProcessed, true);
    assert.equal(instDupData.duplicatePrevented, true);
    assert.equal(instDupData.paymentMode, "MOCK");
    assert.equal(instDupData.paymentStatus, "SIMULATED_SUCCESS");
    assert.equal(instDupData.mockTransactionId, instData.mockTransactionId);
    assert.equal(mockFs.docs.get("installment_plans/quote_inst_mock_1").paidInstallmentsCount, 1);

    assert.equal(networkFetchCalled, false);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});

test("POST /api/payments/mock-success returns 403 when disabled in production and 503 when Firestore unconfigured", async () => {
  const prodServer = createServer({
    keyId: "",
    keySecret: "",
    mockPaymentsEnabled: false,
  });
  await new Promise((resolve) => prodServer.listen(0, "127.0.0.1", resolve));
  const prodPort = prodServer.address().port;
  try {
    const prodRes = await fetch(`http://127.0.0.1:${prodPort}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ orderId: "any_order" }),
    });
    assert.equal(prodRes.status, 403);
  } finally {
    await new Promise((resolve) => prodServer.close(resolve));
  }

  const noFsServer = createServer({
    keyId: "",
    keySecret: "",
    mockPaymentsEnabled: true,
    firestoreClient: { isEnabled: false },
  });
  await new Promise((resolve) => noFsServer.listen(0, "127.0.0.1", resolve));
  const noFsPort = noFsServer.address().port;
  try {
    const noFsRes = await fetch(`http://127.0.0.1:${noFsPort}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ orderId: "any_order" }),
    });
    assert.equal(noFsRes.status, 503);
  } finally {
    await new Promise((resolve) => noFsServer.close(resolve));
  }
});

test("Payments > 1 lakh hide UPI in hosted checkout, reuse unpaid Razorpay orders, return HTML on /checkout error, aggregate duplicate materials, and expose firestoreAdminConfigured", async () => {
  const keyId = "rzp_test_largepay01";
  const keySecret = "sec_largepay_test";
  let orderCreateCount = 0;

  const mockFs = createMockFirestoreClient({
    "materials/mat_steel_1": {
      supplierUid: "sup_steel",
      productName: "TMT Bars 12mm",
      stockQuantity: 500,
      available: true,
    },
    "pending_checkouts/sb_large_101": {
      orderId: "sb_large_101",
      orderNumber: "SB-LRG-101",
      checkoutType: "MATERIAL",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      payeeUid: "sup_steel",
      payeeName: "Apex Steel",
      projectId: "proj_1",
      projectName: "Villa Phase 2",
      deliveryAddress: "Baner, Pune",
      lines: [
        { materialId: "mat_steel_1", productName: "TMT Bars 12mm", unit: "Ton", unitPrice: 60000, quantity: 2, lineTotal: 120000 },
        { materialId: "mat_steel_1", productName: "TMT Bars 12mm", unit: "Ton", unitPrice: 60000, quantity: 1, lineTotal: 60000 },
      ],
      subtotal: 180000,
      bulkDiscountAmount: 0,
      deliveryCharge: 0,
      gstAmount: 0,
      totalAmount: 180000,
      razorpayOrderId: "order_LargeExisting1",
      status: "PENDING",
    },
  });

  const mockFetch = async (url, options = {}) => {
    if (url.endsWith("/orders") && options.method === "POST") {
      orderCreateCount++;
      const body = JSON.parse(options.body);
      return {
        ok: true,
        status: 200,
        text: async () => JSON.stringify({ id: "order_NewCreated1", amount: body.amount, currency: "INR", status: "created", receipt: body.receipt }),
      };
    }
    if (url.endsWith("/orders/order_LargeExisting1")) {
      return {
        ok: true,
        status: 200,
        text: async () => JSON.stringify({ id: "order_LargeExisting1", amount: 18000000, currency: "INR", status: "created", receipt: "SB-LRG-101" }),
      };
    }
    if (url.endsWith("/orders/order_MissingBad")) {
      return { ok: false, status: 404, text: async () => JSON.stringify({ error: { description: "The order_id provided does not exist" } }) };
    }
    if (url.endsWith("/payments/pay_LargePaid1")) {
      return {
        ok: true,
        status: 200,
        text: async () => JSON.stringify({ id: "pay_LargePaid1", order_id: "order_LargeExisting1", status: "captured", amount: 18000000, method: "netbanking" }),
      };
    }
    return { ok: false, status: 404, text: async () => JSON.stringify({ error: { description: "Not found" } }) };
  };

  const server = createServer({
    keyId,
    keySecret,
    fetchImpl: mockFetch,
    firestoreClient: mockFs,
    verifyIdTokenImpl: async () => ({ uid: "cust_uid_1", email: "cust@example.com" }),
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    // 1. Order reuse when pending checkout already has an unpaid Razorpay order matching 1,80,000 INR (18000000 paise)
    const orderRes = await fetch(`${baseUrl}/api/razorpay/orders`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer tok" },
      body: JSON.stringify({ amountPaise: 18000000, orderId: "sb_large_101", receipt: "SB-LRG-101" }),
    });
    assert.equal(orderRes.status, 200);
    const orderJson = await orderRes.json();
    assert.equal(orderJson.razorpayOrderId, "order_LargeExisting1");
    assert.equal(orderJson.amountPaise, 18000000);
    assert.equal(orderCreateCount, 0);

    // 2. Hosted checkout hides UPI above 1,00,000 INR
    const htmlRes = await fetch(`${baseUrl}/checkout?razorpayOrderId=order_LargeExisting1&smartBuildOrderId=sb_large_101`);
    assert.equal(htmlRes.status, 200);
    const html = await htmlRes.text();
    assert.match(html, /"method":"upi"/);
    assert.match(html, /18000000/);

    // 3. /checkout failure returns clean HTML redirect page instead of JSON 500
    const badHtmlRes = await fetch(`${baseUrl}/checkout?razorpayOrderId=order_MissingBad&smartBuildOrderId=sb_large_101`);
    assert.equal(badHtmlRes.status, 404);
    assert.match(badHtmlRes.headers.get("content-type") || "", /text\/html/);
    const badHtml = await badHtmlRes.text();
    assert.match(badHtml, /smartbuild:\/\/payment-callback/);

    // 4. Verify signature + duplicate materialId stock aggregation (2 + 1 = 3 deducted cleanly from 500 -> 497)
    const sig = computeCheckoutSignature("order_LargeExisting1", "pay_LargePaid1", keySecret);
    const verifyRes = await fetch(`${baseUrl}/api/razorpay/verify`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer tok" },
      body: JSON.stringify({
        razorpayOrderId: "order_LargeExisting1",
        razorpayPaymentId: "pay_LargePaid1",
        razorpaySignature: sig,
        smartBuildOrderId: "sb_large_101",
        expectedAmountPaise: 18000000,
      }),
    });
    assert.equal(verifyRes.status, 200);
    const verifyJson = await verifyRes.json();
    assert.equal(verifyJson.verified, true);
    assert.equal(verifyJson.firestoreAdminConfigured, true);
    assert.equal(verifyJson.firestoreUpdated, true);
    assert.equal(mockFs.docs.get("materials/mat_steel_1").stockQuantity, 497);
    assert.equal(mockFs.docs.get("material_orders/sb_large_101").totalAmount, 180000);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }

  // 5. Without Firestore Admin credentials, /api/razorpay/verify returns firestoreAdminConfigured: false
  const noFsServer = createServer({
    keyId,
    keySecret,
    fetchImpl: mockFetch,
    firestoreClient: { isEnabled: false },
  });
  await new Promise((resolve) => noFsServer.listen(0, "127.0.0.1", resolve));
  const noFsPort = noFsServer.address().port;
  try {
    const sig = computeCheckoutSignature("order_LargeExisting1", "pay_LargePaid1", keySecret);
    const noFsVerifyRes = await fetch(`http://127.0.0.1:${noFsPort}/api/razorpay/verify`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        razorpayOrderId: "order_LargeExisting1",
        razorpayPaymentId: "pay_LargePaid1",
        razorpaySignature: sig,
        smartBuildOrderId: "sb_large_101",
        expectedAmountPaise: 18000000,
      }),
    });
    assert.equal(noFsVerifyRes.status, 200);
    const noFsJson = await noFsVerifyRes.json();
    assert.equal(noFsJson.verified, true);
    assert.equal(noFsJson.firestoreAdminConfigured, false);
    assert.equal(noFsJson.firestoreUpdated, false);
  } finally {
    await new Promise((resolve) => noFsServer.close(resolve));
  }
});

test("Full quotation mock payment (>= 1L), sequential 3-step completion, and quotation guardrails", async () => {
  const mockFs = createMockFirestoreClient({
    "pending_checkouts/chk_quote_pending": {
      orderId: "chk_quote_pending",
      orderNumber: "SB-QP-1",
      checkoutType: "QUOTATION",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      payeeUid: "con_1",
      payeeName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Horizon Residences",
      quotationId: "quote_pending_1",
      totalAmount: 150000,
      status: "PENDING",
    },
    "quotations/quote_pending_1": {
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      providerUid: "con_1",
      providerName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Horizon Residences",
      quotedPrice: 150000,
      status: "PENDING",
    },
    "pending_checkouts/chk_quote_large": {
      orderId: "chk_quote_large",
      orderNumber: "SB-QL-1",
      checkoutType: "QUOTATION",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      payeeUid: "con_1",
      payeeName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Horizon Residences",
      quotationId: "quote_large_ok",
      totalAmount: 275000,
      status: "PENDING",
    },
    "quotations/quote_large_ok": {
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      providerUid: "con_1",
      providerName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Horizon Residences",
      quotedPrice: 275000,
      status: "ACCEPTED",
    },
    "pending_checkouts/chk_quote_conflict": {
      orderId: "chk_quote_conflict",
      orderNumber: "SB-QC-1",
      checkoutType: "QUOTATION",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      payeeUid: "con_1",
      payeeName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Horizon Residences",
      quotationId: "quote_inst_seq",
      totalAmount: 300000,
      status: "PENDING",
    },
    "quotations/quote_inst_seq": {
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      providerUid: "con_1",
      providerName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Horizon Residences",
      quotedPrice: 300000,
      installmentCount: 3,
      paidAmount: 0,
      paidInstallmentsCount: 0,
      status: "ACCEPTED",
    },
    "installment_plans/quote_inst_seq": {
      quotationId: "quote_inst_seq",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      contractorUid: "con_1",
      contractorName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Horizon Residences",
      totalAmount: 300000,
      paidAmount: 0,
      paidInstallmentsCount: 0,
      installments: [
        { index: 1, title: "Foundation", amount: 100000, status: "UNPAID" },
        { index: 2, title: "Structure", amount: 100000, status: "UNPAID" },
        { index: 3, title: "Finishing", amount: 100000, status: "UNPAID" },
      ],
    },
    "pending_checkouts/chk_seq_1": {
      orderId: "chk_seq_1",
      orderNumber: "SB-SEQ-1",
      checkoutType: "INSTALLMENT",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      payeeUid: "con_1",
      payeeName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Horizon Residences",
      quotationId: "quote_inst_seq",
      installmentPlanId: "quote_inst_seq",
      installmentIndex: 1,
      totalAmount: 100000,
      status: "PENDING",
    },
    "pending_checkouts/chk_seq_2": {
      orderId: "chk_seq_2",
      orderNumber: "SB-SEQ-2",
      checkoutType: "INSTALLMENT",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      payeeUid: "con_1",
      payeeName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Horizon Residences",
      quotationId: "quote_inst_seq",
      installmentPlanId: "quote_inst_seq",
      installmentIndex: 2,
      totalAmount: 100000,
      status: "PENDING",
    },
    "pending_checkouts/chk_seq_3": {
      orderId: "chk_seq_3",
      orderNumber: "SB-SEQ-3",
      checkoutType: "INSTALLMENT",
      customerUid: "cust_uid_1",
      customerName: "Aarav Sharma",
      payeeUid: "con_1",
      payeeName: "Apex Contractors",
      projectId: "proj_1",
      projectName: "Horizon Residences",
      quotationId: "quote_inst_seq",
      installmentPlanId: "quote_inst_seq",
      installmentIndex: 3,
      totalAmount: 100000,
      status: "PENDING",
    },
  });

  const server = createServer({
    keyId: "",
    keySecret: "",
    mockPaymentsEnabled: true,
    allowUnauthMockInDev: false,
    firestoreClient: mockFs,
    fetchImpl: async () => {
      throw new Error("Razorpay API must never be called during mock demo test");
    },
    verifyIdTokenImpl: async (token) => {
      if (token === "token_cust_1") return { uid: "cust_uid_1", email: "cust@example.com" };
      throw new Error("Invalid token");
    },
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    // 1. Reject full quotation payment when status is PENDING (not ACCEPTED)
    const pendingQuoteRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer token_cust_1" },
      body: JSON.stringify({ orderId: "chk_quote_pending" }),
    });
    assert.equal(pendingQuoteRes.status, 400);

    // 2. Large (> 1 lakh) accepted quotation persists cleanly via Pay Now (Demo)
    const largeQuoteRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer token_cust_1" },
      body: JSON.stringify({ orderId: "chk_quote_large" }),
    });
    assert.equal(largeQuoteRes.status, 200);
    const largeQuoteJson = await largeQuoteRes.json();
    assert.equal(largeQuoteJson.amountInr, 275000);
    assert.equal(largeQuoteJson.amountPaise, 27500000);
    assert.equal(largeQuoteJson.paymentMode, "MOCK");
    assert.equal(largeQuoteJson.paymentStatus, "SIMULATED_SUCCESS");
    assert.equal(mockFs.docs.get("quotations/quote_large_ok").status, "PAID");
    assert.equal(mockFs.docs.get("quotations/quote_large_ok").paidAmount, 275000);

    // 3. Status refresh confirms persisted state
    const statusRes = await fetch(`${baseUrl}/api/payments/status?orderId=chk_quote_large`, {
      headers: { Authorization: "Bearer token_cust_1" },
    });
    assert.equal(statusRes.status, 200);
    const statusJson = await statusRes.json();
    assert.equal(statusJson.verified, true);
    assert.equal(statusJson.orderStatus, "PAID");
    assert.equal(statusJson.amountInr, 275000);

    // 4. Out-of-order installment #2 blocked before installment #1
    const skipRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer token_cust_1" },
      body: JSON.stringify({ orderId: "chk_seq_2", installmentIndex: 2 }),
    });
    assert.equal(skipRes.status, 400);

    // 5. Pay installment #1 -> partial PAID state
    const inst1Res = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer token_cust_1" },
      body: JSON.stringify({ orderId: "chk_seq_1", installmentIndex: 1 }),
    });
    assert.equal(inst1Res.status, 200);
    assert.equal(mockFs.docs.get("installment_plans/quote_inst_seq").paidInstallmentsCount, 1);
    assert.equal(mockFs.docs.get("quotations/quote_inst_seq").status, "ACCEPTED");

    // 6. Full quotation payment rejected once installments have started
    const blockedFullRes = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer token_cust_1" },
      body: JSON.stringify({ orderId: "chk_quote_conflict" }),
    });
    assert.equal(blockedFullRes.status, 400);

    // 7. Complete installments #2 and #3 -> quotation transitions to PAID
    const inst2Res = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer token_cust_1" },
      body: JSON.stringify({ orderId: "chk_seq_2", installmentIndex: 2 }),
    });
    assert.equal(inst2Res.status, 200);

    const inst3Res = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer token_cust_1" },
      body: JSON.stringify({ orderId: "chk_seq_3", installmentIndex: 3 }),
    });
    assert.equal(inst3Res.status, 200);

    assert.equal(mockFs.docs.get("installment_plans/quote_inst_seq").paidInstallmentsCount, 3);
    assert.equal(mockFs.docs.get("installment_plans/quote_inst_seq").paidAmount, 300000);
    assert.equal(mockFs.docs.get("quotations/quote_inst_seq").status, "PAID");
    assert.equal(mockFs.docs.get("quotations/quote_inst_seq").paidInstallmentsCount, 3);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});

test("Cloud Run Metadata ADC, production MOCK_PAYMENTS_ENABLED=true with strict auth, and webhook duplicate protection", async () => {
  assert.equal(resolveMockPaymentsEnabled({ NODE_ENV: "production", MOCK_PAYMENTS_ENABLED: "true" }), true);
  assert.equal(resolveMockPaymentsEnabled({ NODE_ENV: "production", MOCK_PAYMENTS_ENABLED: "false" }), false);
  assert.equal(resolveMockPaymentsEnabled({ NODE_ENV: "production" }), false);

  let metadataHeaderSawGoogleFlavor = false;
  let firestoreBearerSeen = "";
  const adcFetch = async (url, options = {}) => {
    if (url === "http://metadata.test/token") {
      metadataHeaderSawGoogleFlavor = options.headers?.["Metadata-Flavor"] === "Google";
      return {
        ok: true,
        status: 200,
        text: async () => JSON.stringify({ access_token: "adc_token_cloud_run_123", expires_in: 3600 }),
      };
    }
    if (String(url).includes("firestore.googleapis.com/v1/")) {
      firestoreBearerSeen = options.headers?.Authorization || "";
      return {
        ok: true,
        status: 200,
        text: async () =>
          JSON.stringify({
            name: "projects/gen-lang-client-0804225082/databases/smartbuild-db/documents/payments/p1",
            fields: { status: { stringValue: "SUCCESS" } },
          }),
      };
    }
    return { ok: false, status: 404, text: async () => "{}" };
  };

  const adcFs = createFirestoreRestClient({
    projectId: "gen-lang-client-0804225082",
    databaseId: "ai-studio-android-smartbui-fa34dd04-196a-4ee1-b3a6-218cf073a6e5",
    emulatorHost: "",
    serviceAccount: null,
    useMetadataAdc: true,
    metadataTokenUrl: "http://metadata.test/token",
    fetchImpl: adcFetch,
  });
  assert.equal(adcFs.isEnabled, true);
  assert.equal(adcFs.authMode, "adc");
  const fetchedDoc = await adcFs.getDoc("payments/p1");
  assert.equal(fetchedDoc.exists, true);
  assert.equal(fetchedDoc.data.status, "SUCCESS");
  assert.equal(metadataHeaderSawGoogleFlavor, true);
  assert.equal(firestoreBearerSeen, "Bearer adc_token_cloud_run_123");

  // Webhook duplicate delivery + payment.failed handling
  const keySecret = "sec_wh_test_1";
  const webhookSecret = "whsec_cloudrun_1";
  const mockFs = createMockFirestoreClient({
    "pending_checkouts/sb_wh_1": {
      orderId: "sb_wh_1",
      orderNumber: "SB-WH-1",
      checkoutType: "QUOTATION",
      customerUid: "cust_1",
      customerName: "Aarav",
      payeeUid: "con_1",
      payeeName: "Apex",
      projectId: "proj_1",
      quotationId: "quote_wh_1",
      razorpayOrderId: "order_Wh1",
      totalAmount: 120000,
      status: "PENDING",
    },
    "quotations/quote_wh_1": {
      customerUid: "cust_1",
      customerName: "Aarav",
      providerUid: "con_1",
      providerName: "Apex",
      projectId: "proj_1",
      quotedPrice: 120000,
      status: "ACCEPTED",
    },
  });

  const server = createServer({
    keyId: "rzp_test_wh01",
    keySecret,
    webhookSecret,
    firestoreClient: mockFs,
    mockPaymentsEnabled: true,
    allowUnauthMockInDev: false, // Production behavior: mock requires valid Firebase Auth Bearer token
    verifyIdTokenImpl: async () => {
      throw new Error("Invalid token");
    },
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    // /health exposes firestoreAuthMode without secrets
    const healthRes = await fetch(`${baseUrl}/health`);
    const healthJson = await healthRes.json();
    assert.equal(healthJson.ok, true);
    assert.equal(healthJson.webhookConfigured, true);
    assert.equal(healthJson.firestoreAdminConfigured, true);

    // Unauthenticated mock-success in production-auth mode is rejected with 401
    const unauthMock = await fetch(`${baseUrl}/api/payments/mock-success`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ orderId: "sb_wh_1" }),
    });
    assert.equal(unauthMock.status, 401);

    // First captured webhook commits Firestore
    const payload = JSON.stringify({
      event: "order.paid",
      payload: {
        payment: {
          entity: {
            id: "pay_Wh1",
            order_id: "order_Wh1",
            amount: 12000000,
            method: "netbanking",
          },
        },
      },
    });
    const sig = crypto.createHmac("sha256", webhookSecret).update(payload).digest("hex");
    const wh1 = await fetch(`${baseUrl}/api/razorpay/webhook`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-razorpay-signature": sig,
        "x-razorpay-event-id": "evt_1001",
      },
      body: payload,
    });
    assert.equal(wh1.status, 200);
    const wh1Json = await wh1.json();
    assert.equal(wh1Json.duplicate, false);
    assert.equal(wh1Json.firestoreUpdated, true);
    assert.equal(mockFs.docs.get("payments/sb_wh_1").status, "SUCCESS");

    // Duplicate delivery with same x-razorpay-event-id is ignored cleanly
    const wh2 = await fetch(`${baseUrl}/api/razorpay/webhook`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-razorpay-signature": sig,
        "x-razorpay-event-id": "evt_1001",
      },
      body: payload,
    });
    assert.equal(wh2.status, 200);
    const wh2Json = await wh2.json();
    assert.equal(wh2Json.duplicate, true);
    assert.equal(wh2Json.firestoreUpdated, false);

    // Delayed payment.failed webhook must NOT overwrite already-SUCCESS payment
    const failPayload = JSON.stringify({
      event: "payment.failed",
      payload: {
        payment: {
          entity: {
            id: "pay_WhFailLate",
            order_id: "order_Wh1",
            amount: 12000000,
            error_description: "Bank timeout",
          },
        },
      },
    });
    const failSig = crypto.createHmac("sha256", webhookSecret).update(failPayload).digest("hex");
    const whFail = await fetch(`${baseUrl}/api/razorpay/webhook`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-razorpay-signature": failSig,
        "x-razorpay-event-id": "evt_fail_late",
      },
      body: failPayload,
    });
    assert.equal(whFail.status, 200);
    assert.equal(mockFs.docs.get("payments/sb_wh_1").status, "SUCCESS");
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});

test("Razorpay Payment Links end-to-end: creation, idempotent reuse, callback, HMAC verify, webhook, and status sync", async () => {
  const keySecret = "sec_plink_test_999";
  const webhookSecret = "whsec_plink_test_999";
  const mockFs = createMockFirestoreClient({
    "materials/mat_steel_1": {
      supplierUid: "sup_1",
      productName: "TMT Steel Bar",
      stockQuantity: 25,
      available: true,
    },
    "pending_checkouts/sb_mat_8024": {
      orderId: "sb_mat_8024",
      orderNumber: "SB-ORD-8024",
      checkoutType: "MATERIAL",
      customerUid: "cust_pl_1",
      customerName: "Riya Sharma",
      payeeUid: "sup_1",
      payeeName: "Metro Steel",
      projectId: "proj_pl_1",
      projectName: "Horizon Villa",
      deliveryAddress: "14 MG Road, Bengaluru",
      notes: "Unload near gate 2",
      lines: [
        {
          materialId: "mat_steel_1",
          productName: "TMT Steel Bar",
          category: "Steel",
          unit: "kg",
          unitPrice: 80.24,
          quantity: 1,
          lineTotal: 80.24,
        },
      ],
      subtotal: 80.24,
      totalAmount: 80.24,
      status: "PENDING",
    },
    "quotations/quote_high_1": {
      customerUid: "cust_pl_1",
      customerName: "Riya Sharma",
      providerUid: "con_9",
      providerName: "Apex Constructors",
      projectId: "proj_pl_1",
      quotedPrice: 150000,
      status: "ACCEPTED",
    },
    "pending_checkouts/sb_qot_150k": {
      orderId: "sb_qot_150k",
      orderNumber: "SB-QOT-150K",
      checkoutType: "QUOTATION",
      customerUid: "cust_pl_1",
      customerName: "Riya Sharma",
      payeeUid: "con_9",
      payeeName: "Apex Constructors",
      projectId: "proj_pl_1",
      quotationId: "quote_high_1",
      totalAmount: 150000,
      status: "PENDING",
    },
  });

  const razorpayApiCalls = [];
  let plinkCreateCount = 0;
  let qrCreateCount = 0;
  let linkStatusInRzp = "created";
  const fetchMock = async (targetUrl, options = {}) => {
    const urlStr = String(targetUrl);
    const method = (options.method || "GET").toUpperCase();
    const parsedBody = options.body ? JSON.parse(options.body) : null;
    razorpayApiCalls.push({ method, urlStr, parsedBody });

    if (method === "POST" && urlStr.endsWith("/payment_links")) {
      plinkCreateCount++;
      const isMat = parsedBody.reference_id === "SB-ORD-8024";
      const linkId = isMat ? "plink_Mat8024" : "plink_Qot150k";
      return {
        ok: true,
        status: 200,
        text: async () =>
          JSON.stringify({
            id: linkId,
            short_url: `https://rzp.io/i/${linkId}`,
            reference_id: parsedBody.reference_id,
            status: "created",
            amount: parsedBody.amount,
            currency: "INR",
            expire_by: parsedBody.expire_by,
            order_id: isMat ? "order_Mat8024" : "order_Qot150k",
          }),
      };
    }
    if (method === "GET" && urlStr.endsWith("/payment_links/plink_Mat8024")) {
      return {
        ok: true,
        status: 200,
        text: async () =>
          JSON.stringify({
            id: "plink_Mat8024",
            short_url: "https://rzp.io/i/plink_Mat8024",
            reference_id: "SB-ORD-8024",
            status: linkStatusInRzp,
            amount: 8024,
            currency: "INR",
            order_id: "order_Mat8024",
            payments:
              linkStatusInRzp === "paid"
                ? [{ payment_id: "pay_PlinkMat1", status: "captured", amount: 8024 }]
                : [],
          }),
      };
    }
    if (method === "GET" && urlStr.endsWith("/payment_links/plink_Qot150k")) {
      return {
        ok: true,
        status: 200,
        text: async () =>
          JSON.stringify({
            id: "plink_Qot150k",
            short_url: "https://rzp.io/i/plink_Qot150k",
            reference_id: "SB-QOT-150K",
            status: "created",
            amount: 15000000,
            currency: "INR",
            order_id: "order_Qot150k",
          }),
      };
    }
    if (method === "POST" && urlStr.endsWith("/payments/qr_codes")) {
      qrCreateCount++;
      return {
        ok: true,
        status: 200,
        text: async () =>
          JSON.stringify({
            id: "qr_Mat8024",
            image_url: "https://rzp.io/qr/qr_Mat8024.png",
            status: "active",
          }),
      };
    }
    if (method === "GET" && urlStr.endsWith("/payments/pay_PlinkMat1")) {
      return {
        ok: true,
        status: 200,
        text: async () =>
          JSON.stringify({
            id: "pay_PlinkMat1",
            order_id: "order_Mat8024",
            status: "captured",
            amount: 8024,
            currency: "INR",
            method: "upi",
          }),
      };
    }
    if (method === "GET" && urlStr.endsWith("/payments/qr_codes/qr_Mat8024/payments")) {
      return {
        ok: true,
        status: 200,
        text: async () =>
          JSON.stringify({
            items: [
              {
                id: "pay_QrMat1",
                status: "captured",
                amount: 8024,
                currency: "INR",
                method: "upi",
              },
            ],
          }),
      };
    }
    return { ok: false, status: 404, text: async () => JSON.stringify({ error: { description: "Not found" } }) };
  };

  // Live mode key must be blocked with 403
  const liveBlockedServer = createServer({
    keyId: "rzp_live_blocked999",
    keySecret,
    webhookSecret,
    fetchImpl: fetchMock,
    firestoreClient: mockFs,
    verifyIdTokenImpl: async () => ({ uid: "cust_pl_1", email: "riya@example.com" }),
  });
  await new Promise((resolve) => liveBlockedServer.listen(0, "127.0.0.1", resolve));
  try {
    const liveUrl = `http://127.0.0.1:${liveBlockedServer.address().port}`;
    const liveRes = await fetch(`${liveUrl}/api/razorpay/payment-links`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer tok" },
      body: JSON.stringify({ orderId: "sb_mat_8024", amountPaise: 8024 }),
    });
    assert.equal(liveRes.status, 403);
  } finally {
    await new Promise((resolve) => liveBlockedServer.close(resolve));
  }

  const server = createServer({
    keyId: "rzp_test_plink99",
    keySecret,
    webhookSecret,
    fetchImpl: fetchMock,
    firestoreClient: mockFs,
    mockPaymentsEnabled: true,
    verifyIdTokenImpl: async () => ({ uid: "cust_pl_1", email: "riya@example.com" }),
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const baseUrl = `http://127.0.0.1:${server.address().port}`;

  try {
    // 1. Create Material Payment Link (even if client tampers amountPaise=100, authoritative 8024 wins)
    const createMat = await fetch(`${baseUrl}/api/razorpay/payment-links`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer valid_tok" },
      body: JSON.stringify({
        orderId: "sb_mat_8024",
        orderNumber: "SB-ORD-8024",
        amountPaise: 100,
        customerName: "Riya Sharma",
        customerEmail: "riya@example.com",
        customerPhone: "+91 98765 43210",
      }),
    });
    assert.equal(createMat.status, 200);
    const matJson = await createMat.json();
    assert.equal(matJson.paymentLinkId, "plink_Mat8024");
    assert.equal(matJson.shortUrl, "https://rzp.io/i/plink_Mat8024");
    assert.equal(matJson.amountPaise, 8024);
    assert.equal(matJson.qrCodeId, "qr_Mat8024");
    assert.equal(matJson.notifySms, true);
    assert.equal(matJson.notifyEmail, true);
    assert.equal(matJson.testMode, true);
    assert.equal(plinkCreateCount, 1);
    assert.equal(qrCreateCount, 1);

    const postLinkCall = razorpayApiCalls.find((c) => c.method === "POST" && c.urlStr.endsWith("/payment_links"));
    assert.equal(postLinkCall.parsedBody.amount, 8024);
    assert.equal(postLinkCall.parsedBody.currency, "INR");
    assert.equal(postLinkCall.parsedBody.callback_method, "get");
    assert.ok(postLinkCall.parsedBody.callback_url.includes("/checkout/callback?smartbuild_order_id=sb_mat_8024"));
    assert.equal(mockFs.docs.get("pending_checkouts/sb_mat_8024").razorpayPaymentLinkId, "plink_Mat8024");

    // 2. Idempotent reuse on second click before payment
    const reuseMat = await fetch(`${baseUrl}/api/razorpay/payment-links`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer valid_tok" },
      body: JSON.stringify({ orderId: "sb_mat_8024", amountPaise: 8024 }),
    });
    assert.equal(reuseMat.status, 200);
    assert.equal(plinkCreateCount, 1);

    // 3. High-value quotation (> 1L = 15,000,000 paise) creates Payment Link cleanly and skips QR (> 1L limit)
    const createQot = await fetch(`${baseUrl}/api/razorpay/payment-links`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer valid_tok" },
      body: JSON.stringify({ orderId: "sb_qot_150k", orderNumber: "SB-QOT-150K", amountPaise: 15000000 }),
    });
    assert.equal(createQot.status, 200);
    const qotJson = await createQot.json();
    assert.equal(qotJson.paymentLinkId, "plink_Qot150k");
    assert.equal(qotJson.amountPaise, 15000000);
    assert.equal(qotJson.qrCodeId, "");
    assert.equal(qrCreateCount, 1);

    // 4. Callback route forwards Payment Link params to smartbuild://payment-callback
    const cbRes = await fetch(
      `${baseUrl}/checkout/callback?smartbuild_order_id=sb_mat_8024&razorpay_payment_id=pay_PlinkMat1&razorpay_payment_link_id=plink_Mat8024&razorpay_payment_link_reference_id=SB-ORD-8024&razorpay_payment_link_status=paid&razorpay_signature=sig_plink_1`
    );
    assert.equal(cbRes.status, 200);
    const cbHtml = await cbRes.text();
    assert.ok(cbHtml.includes("smartbuild://payment-callback"));
    assert.ok(cbHtml.includes("razorpay_payment_link_id=plink_Mat8024"));
    assert.ok(cbHtml.includes("razorpay_payment_link_reference_id=SB-ORD-8024"));
    assert.ok(cbHtml.includes("razorpay_payment_link_status=paid"));

    // 5. Partial webhook event payment_link.partially_paid must NEVER mark quotation PAID
    const partialBody = JSON.stringify({
      event: "payment_link.partially_paid",
      payload: {
        payment_link: { entity: { id: "plink_Qot150k", reference_id: "SB-QOT-150K", status: "partially_paid" } },
        payment: { entity: { id: "pay_Part1", amount: 500000 } },
      },
    });
    const partialSig = crypto.createHmac("sha256", webhookSecret).update(partialBody).digest("hex");
    const partialWh = await fetch(`${baseUrl}/api/razorpay/webhook`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-razorpay-signature": partialSig,
        "x-razorpay-event-id": "evt_plink_partial_1",
      },
      body: partialBody,
    });
    assert.equal(partialWh.status, 200);
    assert.equal(mockFs.docs.get("quotations/quote_high_1").status, "ACCEPTED");
    assert.equal(mockFs.docs.get("payments/sb_qot_150k"), undefined);

    // 6. Payment Link HMAC verification commits Material Order, Payment, Stock (-1 => 24), Settlement & Pending Checkout
    const validPlinkSig = computePaymentLinkSignature(
      "plink_Mat8024",
      "SB-ORD-8024",
      "paid",
      "pay_PlinkMat1",
      keySecret
    );
    assert.equal(
      verifyPaymentLinkSignature({
        paymentLinkId: "plink_Mat8024",
        paymentLinkReferenceId: "SB-ORD-8024",
        paymentLinkStatus: "paid",
        razorpayPaymentId: "pay_PlinkMat1",
        razorpaySignature: validPlinkSig,
        keySecret,
      }),
      true
    );

    const verifyRes = await fetch(`${baseUrl}/api/razorpay/verify`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Authorization: "Bearer valid_tok" },
      body: JSON.stringify({
        razorpayPaymentLinkId: "plink_Mat8024",
        razorpayPaymentLinkReferenceId: "SB-ORD-8024",
        razorpayPaymentLinkStatus: "paid",
        razorpayPaymentId: "pay_PlinkMat1",
        razorpaySignature: validPlinkSig,
        smartBuildOrderId: "sb_mat_8024",
        expectedAmountPaise: 8024,
      }),
    });
    assert.equal(verifyRes.status, 200);
    const verifyJson = await verifyRes.json();
    assert.equal(verifyJson.verified, true);
    assert.equal(verifyJson.signatureVerified, true);
    assert.equal(verifyJson.firestoreUpdated, true);
    assert.equal(verifyJson.razorpayPaymentLinkId, "plink_Mat8024");
    assert.equal(mockFs.docs.get("payments/sb_mat_8024").status, "SUCCESS");
    assert.equal(mockFs.docs.get("payments/sb_mat_8024").paymentMode, "RAZORPAY");
    assert.equal(mockFs.docs.get("material_orders/sb_mat_8024").orderStatus, "PAYMENT_CONFIRMED");
    assert.equal(mockFs.docs.get("materials/mat_steel_1").stockQuantity, 24);
    assert.equal(mockFs.docs.get("settlements/sb_mat_8024").settlementStatus, "PENDING");
    assert.equal(mockFs.docs.get("pending_checkouts/sb_mat_8024").status, "PAID");

    // 7. GET /api/razorpay/payment-status reconciles via paymentLinkId & qrCodeId
    linkStatusInRzp = "paid";
    const statusRes = await fetch(
      `${baseUrl}/api/razorpay/payment-status?paymentLinkId=plink_Mat8024&qrCodeId=qr_Mat8024&smartBuildOrderId=sb_mat_8024&expectedAmountPaise=8024`,
      { headers: { Authorization: "Bearer valid_tok" } }
    );
    assert.equal(statusRes.status, 200);
    const statusJson = await statusRes.json();
    assert.equal(statusJson.verified, true);
    assert.equal(statusJson.razorpayPaymentLinkId, "plink_Mat8024");
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});




