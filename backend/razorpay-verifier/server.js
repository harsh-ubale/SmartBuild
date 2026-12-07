const http = require("node:http");
const crypto = require("node:crypto");
const fs = require("node:fs");
const path = require("node:path");
const { URL, URLSearchParams } = require("node:url");

function loadEnvFileIfPresent(filePath) {
  try {
    if (!fs.existsSync(filePath)) return;
    const raw = fs.readFileSync(filePath, "utf8");
    for (const line of raw.split(/\r?\n/)) {
      const trimmed = line.trim();
      if (!trimmed || trimmed.startsWith("#")) continue;
      const eqIdx = trimmed.indexOf("=");
      if (eqIdx <= 0) continue;
      const key = trimmed.slice(0, eqIdx).trim();
      let val = trimmed.slice(eqIdx + 1).trim();
      if ((val.startsWith('"') && val.endsWith('"')) || (val.startsWith("'") && val.endsWith("'"))) {
        val = val.slice(1, -1);
      }
      if (key && !(key in process.env) && !val.includes("PLACEHOLDER")) {
        process.env[key] = val;
      }
    }
  } catch {
    // Ignore optional .env load failures
  }
}

loadEnvFileIfPresent(path.join(__dirname, ".env"));
loadEnvFileIfPresent(path.resolve(__dirname, "..", "..", ".env"));

const envPort =
  (process.env.PORT && process.env.PORT !== process.env.NGINX_PORT ? process.env.PORT : "") ||
  process.env.RAZORPAY_BACKEND_PORT ||
  process.env.BACKEND_PORT;
const PORT = parseInt(envPort || "8787", 10);
const HOST = process.env.HOST || "0.0.0.0";
const RAZORPAY_API_BASE = process.env.RAZORPAY_API_BASE || "https://api.razorpay.com/v1";
const DEFAULT_FIREBASE_PROJECT_ID =
  process.env.FIREBASE_PROJECT_ID || process.env.GCLOUD_PROJECT || "gen-lang-client-0804225082";
const DEFAULT_FIRESTORE_DATABASE_ID =
  process.env.FIRESTORE_DATABASE_ID || "ai-studio-android-smartbui-fa34dd04-196a-4ee1-b3a6-218cf073a6e5";
const GOOGLE_CERTS_URL =
  "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com";

function isTestKey(keyId) {
  return typeof keyId === "string" && keyId.trim().startsWith("rzp_test_");
}

function isLiveKey(keyId) {
  return typeof keyId === "string" && keyId.trim().startsWith("rzp_live_");
}

function timingSafeHexEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string") return false;
  const normA = a.trim().toLowerCase();
  const normB = b.trim().toLowerCase();
  if (normA.length === 0 || normA.length !== normB.length) return false;
  return crypto.timingSafeEqual(Buffer.from(normA, "utf8"), Buffer.from(normB, "utf8"));
}

function computeCheckoutSignature(razorpayOrderId, razorpayPaymentId, keySecret) {
  return crypto
    .createHmac("sha256", keySecret)
    .update(`${razorpayOrderId}|${razorpayPaymentId}`)
    .digest("hex");
}

function verifyCheckoutSignature({ razorpayOrderId, razorpayPaymentId, razorpaySignature, keySecret }) {
  if (!razorpayOrderId || !razorpayPaymentId || !razorpaySignature || !keySecret) {
    return false;
  }
  const expected = computeCheckoutSignature(razorpayOrderId, razorpayPaymentId, keySecret);
  return timingSafeHexEqual(expected, razorpaySignature);
}

function computePaymentLinkSignature(
  paymentLinkId,
  paymentLinkReferenceId,
  paymentLinkStatus,
  razorpayPaymentId,
  keySecret
) {
  return crypto
    .createHmac("sha256", keySecret)
    .update(`${paymentLinkId}|${paymentLinkReferenceId}|${paymentLinkStatus}|${razorpayPaymentId}`)
    .digest("hex");
}

function verifyPaymentLinkSignature({
  paymentLinkId,
  paymentLinkReferenceId,
  paymentLinkStatus,
  razorpayPaymentId,
  razorpaySignature,
  keySecret,
}) {
  if (
    !paymentLinkId ||
    !paymentLinkReferenceId ||
    !paymentLinkStatus ||
    !razorpayPaymentId ||
    !razorpaySignature ||
    !keySecret
  ) {
    return false;
  }
  const expected = computePaymentLinkSignature(
    paymentLinkId,
    paymentLinkReferenceId,
    paymentLinkStatus,
    razorpayPaymentId,
    keySecret
  );
  return timingSafeHexEqual(expected, razorpaySignature);
}

function sanitizeCustomerPhone(phone) {
  const digits = String(phone || "").replace(/\D/g, "");
  if (digits.length === 10 && /^[6-9]/.test(digits)) {
    return `+91${digits}`;
  }
  if (digits.length === 12 && digits.startsWith("91") && /^[6-9]/.test(digits.slice(2))) {
    return `+${digits}`;
  }
  if (digits.length >= 10 && digits.length <= 15) {
    return `+${digits}`;
  }
  return "";
}

function sanitizeCustomerEmail(email) {
  const clean = String(email || "").trim().slice(0, 100);
  if (/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(clean)) {
    return clean;
  }
  return "";
}

function verifyWebhookSignature(rawBody, signatureHeader, webhookSecret) {
  if (!rawBody || !signatureHeader || !webhookSecret) return false;
  const expected = crypto
    .createHmac("sha256", webhookSecret)
    .update(rawBody)
    .digest("hex");
  return timingSafeHexEqual(expected, signatureHeader);
}

function buildBasicAuth(keyId, keySecret) {
  return "Basic " + Buffer.from(`${keyId}:${keySecret}`).toString("base64");
}

function roundToPaise(value) {
  return Math.round(Number(value || 0) * 100) / 100;
}

function toPaise(amountInr) {
  return Math.round(roundToPaise(Math.max(0, Number(amountInr || 0))) * 100);
}

function formatInr(amountInr) {
  const rounded = roundToPaise(amountInr);
  const abs = Math.abs(rounded);
  const whole = Math.floor(abs).toString();
  const grouped =
    whole.length <= 3
      ? whole
      : `${whole.slice(0, -3).replace(/\B(?=(\d{2})+(?!\d))/g, ",")},${whole.slice(-3)}`;
  const paise = Math.round((abs - Math.floor(abs)) * 100);
  const frac = paise > 0 ? `.${String(paise).padStart(2, "0")}` : "";
  return `${rounded < 0 ? "-" : ""}₹${grouped}${frac}`;
}

function escapeHtml(str) {
  return String(str || "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function safeJsonForScript(obj) {
  return JSON.stringify(obj)
    .replace(/</g, "\\u003c")
    .replace(/>/g, "\\u003e")
    .replace(/&/g, "\\u0026");
}

function buildSmartBuildCallbackUrl(params) {
  const sp = new URLSearchParams();
  Object.entries(params || {}).forEach(([k, v]) => {
    if (v !== undefined && v !== null && String(v).length > 0) {
      sp.set(k, String(v));
    }
  });
  return `smartbuild://payment-callback?${sp.toString()}`;
}

function readRawBody(req, maxBytes = 1024 * 1024) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on("data", (chunk) => {
      total += chunk.length;
      if (total > maxBytes) {
        reject(new Error("Payload too large"));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => resolve(Buffer.concat(chunks).toString("utf8")));
    req.on("error", reject);
  });
}

async function readJsonBody(req, maxBytes = 1024 * 1024) {
  const raw = await readRawBody(req, maxBytes);
  if (!raw.trim()) return { raw: "", json: {} };
  try {
    return { raw, json: JSON.parse(raw) };
  } catch {
    throw new Error("Invalid JSON body");
  }
}

function sendJson(res, statusCode, payload) {
  const body = JSON.stringify(payload);
  res.writeHead(statusCode, {
    "Content-Type": "application/json; charset=utf-8",
    "Content-Length": Buffer.byteLength(body),
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff",
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, Authorization, x-razorpay-signature",
  });
  res.end(body);
}

function sendHtml(res, statusCode, html) {
  res.writeHead(statusCode, {
    "Content-Type": "text/html; charset=utf-8",
    "Content-Length": Buffer.byteLength(html),
    "Cache-Control": "no-store",
  });
  res.end(html);
}

// --- Firestore REST v1 Value Converters ---

const SERVER_TIMESTAMP_SENTINEL = Symbol("SERVER_TIMESTAMP");

function toFsValue(val) {
  if (val === null || val === undefined) return { nullValue: null };
  if (typeof val === "boolean") return { booleanValue: val };
  if (typeof val === "number") {
    if (Number.isInteger(val)) return { integerValue: String(val) };
    return { doubleValue: val };
  }
  if (typeof val === "string") return { stringValue: val };
  if (val instanceof Date) return { timestampValue: val.toISOString() };
  if (Array.isArray(val)) {
    return { arrayValue: { values: val.map((item) => toFsValue(item)) } };
  }
  if (typeof val === "object") {
    const fields = {};
    for (const [k, v] of Object.entries(val)) {
      if (v === SERVER_TIMESTAMP_SENTINEL) continue;
      if (v !== undefined) fields[k] = toFsValue(v);
    }
    return { mapValue: { fields } };
  }
  return { stringValue: String(val) };
}

function fromFsValue(v) {
  if (!v || typeof v !== "object") return null;
  if ("nullValue" in v) return null;
  if ("booleanValue" in v) return Boolean(v.booleanValue);
  if ("integerValue" in v) return Number(v.integerValue);
  if ("doubleValue" in v) return Number(v.doubleValue);
  if ("stringValue" in v) return String(v.stringValue);
  if ("timestampValue" in v) return String(v.timestampValue);
  if ("arrayValue" in v) {
    return Array.isArray(v.arrayValue?.values) ? v.arrayValue.values.map(fromFsValue) : [];
  }
  if ("mapValue" in v) {
    const out = {};
    for (const [k, fv] of Object.entries(v.mapValue?.fields || {})) {
      out[k] = fromFsValue(fv);
    }
    return out;
  }
  return null;
}

function fromFsDoc(doc) {
  if (!doc || !doc.name) return { exists: false };
  const parts = doc.name.split("/");
  const id = parts[parts.length - 1];
  const data = {};
  for (const [k, fv] of Object.entries(doc.fields || {})) {
    data[k] = fromFsValue(fv);
  }
  return {
    exists: true,
    id,
    name: doc.name,
    updateTime: doc.updateTime,
    data,
  };
}

function splitServerTimestamps(obj) {
  const plainFields = {};
  const timestampFields = [];
  for (const [k, v] of Object.entries(obj)) {
    if (v === SERVER_TIMESTAMP_SENTINEL) {
      timestampFields.push(k);
    } else if (v !== undefined) {
      plainFields[k] = toFsValue(v);
    }
  }
  return { plainFields, timestampFields };
}

function loadServiceAccountConfig() {
  const rawJson = process.env.FIREBASE_SERVICE_ACCOUNT_JSON;
  if (rawJson && rawJson.trim().startsWith("{")) {
    return JSON.parse(rawJson);
  }
  const filePath =
    (rawJson && rawJson.trim()) ||
    process.env.FIREBASE_SERVICE_ACCOUNT_PATH ||
    process.env.GOOGLE_APPLICATION_CREDENTIALS ||
    "";
  if (filePath && fs.existsSync(filePath)) {
    return JSON.parse(fs.readFileSync(filePath, "utf8"));
  }
  return null;
}

function base64UrlEncode(input) {
  return Buffer.from(input)
    .toString("base64")
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/g, "");
}

function base64UrlDecode(str) {
  const padded = str.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((str.length + 3) % 4);
  return Buffer.from(padded, "base64");
}

function createGoogleTokenProvider(serviceAccount, fetchImpl) {
  let cachedToken = "";
  let expiresAtMs = 0;

  return async function getAccessToken() {
    if (cachedToken && Date.now() < expiresAtMs - 60_000) {
      return cachedToken;
    }
    if (!serviceAccount?.client_email || !serviceAccount?.private_key) {
      return null;
    }
    const nowSec = Math.floor(Date.now() / 1000);
    const header = base64UrlEncode(JSON.stringify({ alg: "RS256", typ: "JWT" }));
    const claims = base64UrlEncode(
      JSON.stringify({
        iss: serviceAccount.client_email,
        scope: "https://www.googleapis.com/auth/datastore",
        aud: serviceAccount.token_uri || "https://oauth2.googleapis.com/token",
        iat: nowSec,
        exp: nowSec + 3600,
      })
    );
    const signingInput = `${header}.${claims}`;
    const signer = crypto.createSign("RSA-SHA256");
    signer.update(signingInput);
    const signature = base64UrlEncode(signer.sign(serviceAccount.private_key));
    const assertion = `${signingInput}.${signature}`;

    const resp = await fetchImpl(serviceAccount.token_uri || "https://oauth2.googleapis.com/token", {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({
        grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
        assertion,
      }).toString(),
    });
    const text = await resp.text();
    const json = text ? JSON.parse(text) : {};
    if (!resp.ok || !json.access_token) {
      throw new Error(json.error_description || json.error || `OAuth token error HTTP ${resp.status}`);
    }
    cachedToken = json.access_token;
    expiresAtMs = Date.now() + Number(json.expires_in || 3600) * 1000;
    return cachedToken;
  };
}

const DEFAULT_METADATA_TOKEN_URL =
  "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token";

function createMetadataTokenProvider(metadataTokenUrl = DEFAULT_METADATA_TOKEN_URL, fetchImpl = globalThis.fetch) {
  let cachedToken = "";
  let expiresAtMs = 0;

  return async function getMetadataAccessToken() {
    if (cachedToken && Date.now() < expiresAtMs - 60_000) {
      return cachedToken;
    }
    const resp = await fetchImpl(metadataTokenUrl, {
      method: "GET",
      headers: { "Metadata-Flavor": "Google" },
    });
    const text = await resp.text();
    let json = {};
    try {
      json = text ? JSON.parse(text) : {};
    } catch {
      json = {};
    }
    if (!resp.ok || !json.access_token) {
      throw new Error(json.error_description || json.error || `Metadata ADC token error HTTP ${resp.status}`);
    }
    cachedToken = json.access_token;
    expiresAtMs = Date.now() + Number(json.expires_in || 3600) * 1000;
    return cachedToken;
  };
}

function resolveMockPaymentsEnabled(env = process.env) {
  const explicit = env.MOCK_PAYMENTS_ENABLED ?? env.ENABLE_MOCK_PAYMENTS;
  if (explicit !== undefined && String(explicit).trim() !== "") {
    return String(explicit).trim().toLowerCase() === "true";
  }
  return env.NODE_ENV !== "production";
}

function createFirebaseIdTokenVerifier({ projectId, fetchImpl }) {
  let cachedCerts = null;
  let certsExpiresAtMs = 0;

  async function fetchPublicCerts() {
    if (cachedCerts && Date.now() < certsExpiresAtMs) {
      return cachedCerts;
    }
    const resp = await fetchImpl(GOOGLE_CERTS_URL);
    if (!resp.ok) {
      throw new Error(`Failed to fetch Firebase Auth public certificates (HTTP ${resp.status})`);
    }
    const cc = resp.headers?.get ? resp.headers.get("cache-control") || "" : "";
    const maxAgeMatch = /max-age=(\d+)/i.exec(cc);
    const ttlMs = maxAgeMatch ? Number(maxAgeMatch[1]) * 1000 : 300_000;
    cachedCerts = await resp.json();
    certsExpiresAtMs = Date.now() + Math.max(60_000, ttlMs);
    return cachedCerts;
  }

  return async function verifyIdToken(idToken) {
    const parts = String(idToken || "").trim().split(".");
    if (parts.length !== 3) {
      throw new Error("Malformed Firebase ID token.");
    }
    const [headerB64, payloadB64, sigB64] = parts;
    const header = JSON.parse(base64UrlDecode(headerB64).toString("utf8"));
    const payload = JSON.parse(base64UrlDecode(payloadB64).toString("utf8"));

    if (header.alg !== "RS256" || !header.kid) {
      throw new Error("Unsupported Firebase ID token algorithm.");
    }
    const nowSec = Math.floor(Date.now() / 1000);
    if (payload.aud !== projectId) {
      throw new Error("Firebase ID token audience mismatch.");
    }
    if (payload.iss !== `https://securetoken.google.com/${projectId}`) {
      throw new Error("Firebase ID token issuer mismatch.");
    }
    if (!payload.sub || typeof payload.sub !== "string") {
      throw new Error("Firebase ID token missing subject UID.");
    }
    if (!payload.exp || Number(payload.exp) <= nowSec) {
      throw new Error("Firebase ID token expired.");
    }
    if (payload.iat && Number(payload.iat) > nowSec + 300) {
      throw new Error("Firebase ID token issued in the future.");
    }

    const certs = await fetchPublicCerts();
    const certPem = certs[header.kid];
    if (!certPem) {
      throw new Error("Firebase ID token signing key not found.");
    }
    const verifier = crypto.createVerify("RSA-SHA256");
    verifier.update(`${headerB64}.${payloadB64}`);
    const sigBuf = base64UrlDecode(sigB64);
    if (!verifier.verify(certPem, sigBuf)) {
      throw new Error("Invalid Firebase ID token signature.");
    }
    return {
      uid: payload.sub,
      email: payload.email || "",
      emailVerified: Boolean(payload.email_verified),
    };
  };
}

function createFirestoreRestClient({
  projectId,
  databaseId,
  emulatorHost = process.env.FIRESTORE_EMULATOR_HOST || "",
  serviceAccount = loadServiceAccountConfig(),
  useMetadataAdc = Boolean(
    process.env.K_SERVICE ||
      process.env.CLOUD_RUN_JOB ||
      String(process.env.USE_METADATA_ADC || "").trim().toLowerCase() === "true"
  ),
  metadataTokenUrl = process.env.METADATA_ADC_TOKEN_URL || DEFAULT_METADATA_TOKEN_URL,
  fetchImpl = globalThis.fetch,
}) {
  const cleanEmulator = String(emulatorHost || "").trim();
  const hasServiceAccount = Boolean(serviceAccount?.client_email && serviceAccount?.private_key);
  const hasMetadataAdc = Boolean(!cleanEmulator && !hasServiceAccount && useMetadataAdc);
  const authMode = cleanEmulator
    ? "emulator"
    : hasServiceAccount
      ? "service_account"
      : hasMetadataAdc
        ? "adc"
        : "none";
  const isEnabled = authMode !== "none";
  const baseUrl = cleanEmulator
    ? `http://${cleanEmulator}/v1/projects/${projectId}/databases/${databaseId}`
    : `https://firestore.googleapis.com/v1/projects/${projectId}/databases/${databaseId}`;
  const docRootName = `projects/${projectId}/databases/${databaseId}/documents`;
  const getToken = hasServiceAccount
    ? createGoogleTokenProvider(serviceAccount, fetchImpl)
    : hasMetadataAdc
      ? createMetadataTokenProvider(metadataTokenUrl, fetchImpl)
      : null;

  async function authHeaders() {
    if (cleanEmulator) {
      return {
        Authorization: "Bearer owner",
        "Content-Type": "application/json",
      };
    }
    const token = getToken ? await getToken() : null;
    if (!token) {
      throw new Error("Firestore credentials are not configured on backend (attach Cloud Run ADC or set FIREBASE_SERVICE_ACCOUNT_JSON).");
    }
    return {
      Authorization: `Bearer ${token}`,
      "Content-Type": "application/json",
    };
  }

  async function getDoc(relPath) {
    const cleanRel = relPath.replace(/^\/+/, "");
    const headers = await authHeaders();
    const resp = await fetchImpl(`${baseUrl}/documents/${cleanRel}`, { method: "GET", headers });
    if (resp.status === 404) return { exists: false, id: cleanRel.split("/").pop() };
    const text = await resp.text();
    const json = text ? JSON.parse(text) : {};
    if (!resp.ok) {
      throw new Error(json?.error?.message || `Firestore GET HTTP ${resp.status}`);
    }
    return fromFsDoc(json);
  }

  async function runQuery(collectionId, fieldPath, value) {
    const headers = await authHeaders();
    const resp = await fetchImpl(`${baseUrl}/documents:runQuery`, {
      method: "POST",
      headers,
      body: JSON.stringify({
        structuredQuery: {
          from: [{ collectionId }],
          where: {
            fieldFilter: {
              field: { fieldPath },
              op: "EQUAL",
              value: toFsValue(value),
            },
          },
          limit: 5,
        },
      }),
    });
    const text = await resp.text();
    const arr = text ? JSON.parse(text) : [];
    if (!resp.ok) {
      throw new Error(arr?.error?.message || `Firestore runQuery HTTP ${resp.status}`);
    }
    return (Array.isArray(arr) ? arr : [])
      .filter((row) => row && row.document)
      .map((row) => fromFsDoc(row.document));
  }

  function makeSetWrite(relPath, payload, precondition = null) {
    const cleanRel = relPath.replace(/^\/+/, "");
    const { plainFields, timestampFields } = splitServerTimestamps(payload);
    const write = {
      update: {
        name: `${docRootName}/${cleanRel}`,
        fields: plainFields,
      },
    };
    if (precondition) write.currentDocument = precondition;
    if (timestampFields.length > 0) {
      write.updateTransforms = timestampFields.map((fieldPath) => ({
        fieldPath,
        setToServerValue: "REQUEST_TIME",
      }));
    }
    return write;
  }

  function makePatchWrite(relPath, patchFields, precondition = { exists: true }) {
    const cleanRel = relPath.replace(/^\/+/, "");
    const { plainFields, timestampFields } = splitServerTimestamps(patchFields);
    const write = {
      update: {
        name: `${docRootName}/${cleanRel}`,
        fields: plainFields,
      },
      updateMask: {
        fieldPaths: [...Object.keys(plainFields), ...timestampFields],
      },
    };
    if (precondition) write.currentDocument = precondition;
    if (timestampFields.length > 0) {
      write.updateTransforms = timestampFields.map((fieldPath) => ({
        fieldPath,
        setToServerValue: "REQUEST_TIME",
      }));
    }
    return write;
  }

  async function commit(writes) {
    if (!writes || writes.length === 0) return;
    const headers = await authHeaders();
    const resp = await fetchImpl(`${baseUrl}/documents:commit`, {
      method: "POST",
      headers,
      body: JSON.stringify({ writes }),
    });
    const text = await resp.text();
    const json = text ? JSON.parse(text) : {};
    if (!resp.ok) {
      throw new Error(json?.error?.message || `Firestore commit HTTP ${resp.status}`);
    }
    return json;
  }

  return {
    isEnabled,
    authMode,
    getDoc,
    runQuery,
    makeSetWrite,
    makePatchWrite,
    commit,
  };
}

function parseFormBody(raw) {
  const out = {};
  const sp = new URLSearchParams(raw || "");
  for (const [k, v] of sp.entries()) {
    out[k] = v;
  }
  return out;
}

function renderHostedCheckoutHtml({
  keyId,
  order,
  smartBuildOrderId,
  orderNumber,
  title,
  payeeName,
  installmentIndex,
  customerName,
  customerEmail,
  customerPhone,
  callbackOrigin,
}) {
  const rzpOrderId = String(order.id || "");
  const amountPaise = Number(order.amount || 0);
  const currency = String(order.currency || "INR");
  const isAlreadyPaid = String(order.status || "").toLowerCase() === "paid";
  const formattedAmount = formatInr(amountPaise / 100);
  const safeOrderNum = orderNumber || order.receipt || smartBuildOrderId || rzpOrderId;
  const description = (title || `SmartBuild Order ${safeOrderNum}`).slice(0, 240);

  const options = {
    key: keyId,
    amount: amountPaise,
    currency,
    name: "SmartBuild",
    description,
    order_id: rzpOrderId,
    callback_url: `${callbackOrigin}/checkout/callback${smartBuildOrderId ? `?smartbuild_order_id=${encodeURIComponent(smartBuildOrderId)}` : ""}`,
    prefill: {
      ...(customerName ? { name: customerName.slice(0, 80) } : {}),
      ...(customerEmail ? { email: customerEmail.slice(0, 100) } : {}),
      ...(customerPhone ? { contact: customerPhone.replace(/[^0-9+]/g, "").slice(0, 15) } : {}),
    },
    notes: {
      smartbuild_order_id: smartBuildOrderId || order.notes?.order_id || "",
      smartbuild_order_number: safeOrderNum,
      payee_name: payeeName || "",
      ...(installmentIndex ? { installment_index: String(installmentIndex) } : {}),
    },
    ...(amountPaise > 10000000 ? { config: { display: { hide: [{ method: "upi" }] } } } : {}),
    theme: { color: "#EA580C" },
  };

  const cancelUrl = buildSmartBuildCallbackUrl({
    status: "cancelled",
    razorpay_order_id: rzpOrderId,
    smartbuild_order_id: smartBuildOrderId || "",
  });

  const paidFallbackUrl = buildSmartBuildCallbackUrl({
    status: "success",
    razorpay_order_id: rzpOrderId,
    smartbuild_order_id: smartBuildOrderId || "",
  });

  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0">
  <title>SmartBuild Razorpay Test Checkout</title>
  <script src="https://checkout.razorpay.com/v1/checkout.js"></script>
  <style>
    * { box-sizing: border-box; }
    body {
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      background: #F8FAFC;
      color: #0F172A;
      margin: 0;
      padding: 20px;
      display: flex;
      align-items: center;
      justify-content: center;
      min-height: 100vh;
    }
    .card {
      background: #FFFFFF;
      border: 1px solid #E2E8F0;
      border-radius: 20px;
      padding: 24px;
      max-width: 420px;
      width: 100%;
      box-shadow: 0 10px 30px rgba(15, 23, 42, 0.08);
    }
    .badge {
      display: inline-block;
      background: #FEF3C7;
      color: #B45309;
      font-size: 11px;
      font-weight: 700;
      letter-spacing: 0.5px;
      padding: 4px 10px;
      border-radius: 999px;
      margin-bottom: 10px;
    }
    h2 { margin: 0 0 4px 0; font-size: 20px; }
    .sub { color: #475569; font-size: 14px; margin: 0 0 16px 0; }
    .summary {
      background: #FFF7ED;
      border: 1px solid #FDBA74;
      border-radius: 14px;
      padding: 14px;
      margin-bottom: 18px;
    }
    .amt { font-size: 26px; font-weight: 800; color: #C2410C; margin-top: 6px; }
    .meta { font-size: 12px; color: #64748B; margin-top: 4px; word-break: break-all; }
    .btn {
      display: block;
      width: 100%;
      text-align: center;
      text-decoration: none;
      background: #EA580C;
      color: #FFFFFF;
      border: none;
      border-radius: 12px;
      padding: 14px 18px;
      font-size: 15px;
      font-weight: 700;
      cursor: pointer;
      margin-top: 10px;
    }
    .btn-secondary {
      background: #F1F5F9;
      color: #0F172A;
      border: 1px solid #CBD5E1;
    }
    .status {
      margin-top: 14px;
      padding: 12px;
      border-radius: 10px;
      background: #EFF6FF;
      color: #1E40AF;
      font-size: 13px;
      line-height: 1.45;
    }
  </style>
</head>
<body>
  <div class="card">
    <span class="badge">RAZORPAY TEST MODE</span>
    <h2>SmartBuild Checkout</h2>
    <p class="sub">${escapeHtml(description)}</p>
    <div class="summary">
      <div style="font-size:13px;font-weight:600;">Payee: SmartBuild${payeeName ? " • " + escapeHtml(payeeName) : ""}</div>
      <div class="amt">${escapeHtml(formattedAmount)}</div>
      <div class="meta">SmartBuild Order: ${escapeHtml(safeOrderNum)}</div>
      <div class="meta">Razorpay Order: ${escapeHtml(rzpOrderId)}</div>
    </div>
    <div id="statusBox" class="status">${
      isAlreadyPaid
        ? "This Razorpay order is already paid. Return to SmartBuild to view your verified receipt."
        : "Launching Razorpay Test Mode Checkout..."
    }</div>
    ${
      isAlreadyPaid
        ? `<a id="returnAppBtn" class="btn" href="${escapeHtml(paidFallbackUrl)}">Return to SmartBuild</a>`
        : `<button id="payBtn" type="button" class="btn" onclick="openCheckout()">Pay ${escapeHtml(formattedAmount)} Now</button>
           <a id="returnAppBtn" class="btn btn-secondary" href="${escapeHtml(cancelUrl)}">Cancel & Return to SmartBuild</a>
           <div class="meta" style="margin-top:12px;text-align:center;">${
             amountPaise > 10000000
               ? "Amounts above ₹1,00,000 exceed NPCI UPI limits. Select <strong>Card</strong> (4111&nbsp;1111&nbsp;1111&nbsp;1111) or <strong>Netbanking</strong> in Razorpay Checkout."
               : "Test UPI IDs: <strong>success@razorpay</strong> (success) • <strong>failure@razorpay</strong> (failure) • or Test Card / Netbanking"
           }</div>`
    }
  </div>
  <script>
    var options = ${safeJsonForScript(options)};
    var smartBuildOrderId = ${safeJsonForScript(smartBuildOrderId || "")};
    var cancelReturnUrl = ${safeJsonForScript(cancelUrl)};

    function toDeepLink(params) {
      var qs = Object.keys(params)
        .filter(function(k) { return params[k] !== undefined && params[k] !== null && String(params[k]).length > 0; })
        .map(function(k) { return encodeURIComponent(k) + "=" + encodeURIComponent(String(params[k])); })
        .join("&");
      return "smartbuild://payment-callback?" + qs;
    }

    function returnToApp(url, statusText) {
      var box = document.getElementById("statusBox");
      if (box) box.innerText = statusText;
      var btn = document.getElementById("returnAppBtn");
      if (btn) {
        btn.href = url;
        btn.className = "btn";
        btn.innerText = "Return to SmartBuild";
      }
      setTimeout(function() { window.location.href = url; }, 120);
    }

    function openCheckout() {
      var box = document.getElementById("statusBox");
      if (typeof Razorpay === "undefined") {
        if (box) box.innerText = "Failed to load Razorpay Checkout script. Check internet connectivity and retry.";
        return;
      }
      options.handler = function(resp) {
        var deepLink = toDeepLink({
          status: "success",
          razorpay_payment_id: resp.razorpay_payment_id || "",
          razorpay_order_id: resp.razorpay_order_id || options.order_id,
          razorpay_signature: resp.razorpay_signature || "",
          smartbuild_order_id: smartBuildOrderId
        });
        returnToApp(deepLink, "Payment completed in Razorpay Test Mode! Returning to SmartBuild for verification...");
      };
      options.modal = {
        ondismiss: function() {
          returnToApp(cancelReturnUrl, "Checkout dismissed. Returning to SmartBuild...");
        }
      };
      var rzp = new Razorpay(options);
      rzp.on("payment.failed", function(resp) {
        var err = (resp && resp.error) ? resp.error : {};
        var meta = err.metadata || {};
        var failLink = toDeepLink({
          status: "failed",
          razorpay_order_id: meta.order_id || options.order_id,
          razorpay_payment_id: meta.payment_id || "",
          error_code: err.code || "PAYMENT_FAILED",
          error_description: err.description || "Payment declined in Razorpay Test Mode.",
          smartbuild_order_id: smartBuildOrderId
        });
        returnToApp(failLink, "Payment failed in Razorpay Test Mode. Returning to SmartBuild...");
      });
      rzp.open();
    }

    ${
      isAlreadyPaid
        ? `setTimeout(function() { window.location.href = ${safeJsonForScript(paidFallbackUrl)}; }, 250);`
        : `window.addEventListener("load", function() { setTimeout(openCheckout, 200); });`
    }
  </script>
</body>
</html>`;
}

function renderCallbackRedirectHtml(deepLinkUrl, titleText, subtitleText) {
  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>Returning to SmartBuild</title>
  <style>
    body {
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      background: #F8FAFC;
      color: #0F172A;
      margin: 0;
      padding: 20px;
      display: flex;
      align-items: center;
      justify-content: center;
      min-height: 100vh;
    }
    .card {
      background: #FFFFFF;
      border: 1px solid #E2E8F0;
      border-radius: 18px;
      padding: 24px;
      max-width: 400px;
      width: 100%;
      text-align: center;
    }
    .btn {
      display: block;
      margin-top: 16px;
      padding: 14px 18px;
      background: #EA580C;
      color: #FFFFFF;
      text-decoration: none;
      border-radius: 12px;
      font-weight: 700;
    }
  </style>
</head>
<body>
  <div class="card">
    <h2 style="margin:0 0 8px 0;">${escapeHtml(titleText)}</h2>
    <p style="color:#475569;font-size:14px;">${escapeHtml(subtitleText)}</p>
    <a class="btn" href="${escapeHtml(deepLinkUrl)}">Return to SmartBuild</a>
  </div>
  <script>
    window.location.replace(${safeJsonForScript(deepLinkUrl)});
  </script>
</body>
</html>`;
}

function createServer({
  keyId = process.env.RAZORPAY_KEY_ID || "",
  keySecret = process.env.RAZORPAY_KEY_SECRET || "",
  webhookSecret = process.env.RAZORPAY_WEBHOOK_SECRET || process.env.RAZORPAY_KEY_SECRET || "",
  fetchImpl = globalThis.fetch,
  apiBase = RAZORPAY_API_BASE,
  firebaseProjectId = DEFAULT_FIREBASE_PROJECT_ID,
  firestoreDatabaseId = DEFAULT_FIRESTORE_DATABASE_ID,
  firestoreClient = null,
  verifyIdTokenImpl = null,
  mockPaymentsEnabled = resolveMockPaymentsEnabled(process.env),
  allowUnauthMockInDev = process.env.NODE_ENV !== "production" && resolveMockPaymentsEnabled(process.env),
} = {}) {
  const webhookEventsByOrderId = new Map();
  const webhookEventsByPaymentId = new Map();
  const webhookEventsByPaymentLinkId = new Map();
  const processedWebhookKeys = new Set();

  const fsClient =
    firestoreClient ||
    createFirestoreRestClient({
      projectId: firebaseProjectId,
      databaseId: firestoreDatabaseId,
      fetchImpl,
    });

  const verifyIdToken =
    verifyIdTokenImpl ||
    createFirebaseIdTokenVerifier({
      projectId: firebaseProjectId,
      fetchImpl,
    });

  async function authenticateCaller(req) {
    const authHeader = String(req.headers.authorization || "");
    if (!authHeader.startsWith("Bearer ")) {
      return null;
    }
    const token = authHeader.slice("Bearer ".length).trim();
    if (!token) return null;
    return verifyIdToken(token);
  }

  async function rzpRequest(method, path, bodyObj) {
    const cleanKey = keyId.trim();
    const cleanSecret = keySecret.trim();
    if (isLiveKey(cleanKey)) {
      const err = new Error("Live Mode Razorpay keys (rzp_live_*) are blocked. SmartBuild permits Test Mode (rzp_test_*) only.");
      err.statusCode = 403;
      throw err;
    }
    if (!cleanKey || !cleanSecret) {
      const err = new Error("RAZORPAY_KEY_ID and RAZORPAY_KEY_SECRET are required on the verifier backend.");
      err.statusCode = 500;
      throw err;
    }
    if (!isTestKey(cleanKey)) {
      const err = new Error("Only Razorpay Test Mode keys (rzp_test_*) are permitted in SmartBuild.");
      err.statusCode = 400;
      throw err;
    }
    const resp = await fetchImpl(`${apiBase}${path}`, {
      method,
      headers: {
        Authorization: buildBasicAuth(cleanKey, cleanSecret),
        "Content-Type": "application/json",
        Accept: "application/json",
      },
      body: bodyObj ? JSON.stringify(bodyObj) : undefined,
    });
    const text = await resp.text();
    let parsed = {};
    try {
      parsed = text ? JSON.parse(text) : {};
    } catch {
      parsed = { raw: text };
    }
    if (!resp.ok) {
      const rawDesc = parsed?.error?.description || `Razorpay API HTTP ${resp.status}`;
      let msg = rawDesc;
      if (/exceeds maximum amount/i.test(rawDesc) && bodyObj?.amount) {
        msg = `${rawDesc} Requested ${formatInr(Number(bodyObj.amount) / 100)} exceeds the single-transaction cap on this Razorpay Test account. Split into milestones or raise the account limit in Razorpay Dashboard.`;
      }
      const err = new Error(msg);
      err.statusCode = resp.status;
      throw err;
    }
    return parsed;
  }

  async function findPendingCheckout({ smartBuildOrderId, razorpayOrderId, razorpayPaymentLinkId }) {
    if (smartBuildOrderId) {
      const snap = await fsClient.getDoc(`pending_checkouts/${smartBuildOrderId}`);
      if (snap.exists) return snap;
    }
    if (razorpayPaymentLinkId) {
      const rows = await fsClient.runQuery("pending_checkouts", "razorpayPaymentLinkId", razorpayPaymentLinkId);
      if (rows.length > 0) return rows[0];
    }
    if (razorpayOrderId) {
      const rows = await fsClient.runQuery("pending_checkouts", "razorpayOrderId", razorpayOrderId);
      if (rows.length > 0) return rows[0];
    }
    return null;
  }

  async function finalizeFailedAttemptInFirestore({
    smartBuildOrderId,
    callerUid,
    razorpayOrderId,
    razorpayPaymentLinkId = "",
    razorpayPaymentId,
    razorpaySignature,
    verificationSource,
    failureReason,
  }) {
    if (!fsClient?.isEnabled) return { firestoreUpdated: false };
    const pendingSnap = await findPendingCheckout({
      smartBuildOrderId,
      razorpayOrderId,
      razorpayPaymentLinkId,
    });
    if (!pendingSnap || !pendingSnap.exists) return { firestoreUpdated: false };
    const pending = pendingSnap.data;
    if (callerUid && pending.customerUid !== callerUid) {
      const err = new Error("Only the owning customer can update this checkout.");
      err.statusCode = 403;
      throw err;
    }
    const orderId = pending.orderId || pendingSnap.id;
    const paySnap = await fsClient.getDoc(`payments/${orderId}`);
    if (paySnap.exists && paySnap.data.status === "SUCCESS") {
      return { firestoreUpdated: true, alreadyPaid: true };
    }

    const writes = [];
    if (paySnap.exists) {
      writes.push(
        fsClient.makePatchWrite(`payments/${orderId}`, {
          status: "FAILED",
          razorpayOrderId: razorpayOrderId || pending.razorpayOrderId || "",
          razorpayPaymentId: razorpayPaymentId || "",
          razorpaySignature: razorpaySignature || "",
          signatureVerified: false,
          verificationSource: verificationSource || "BACKEND_FAILED",
          updatedAt: SERVER_TIMESTAMP_SENTINEL,
        })
      );
    } else {
      const providerUid = pending.payeeUid || "";
      const participants = Array.from(new Set([pending.customerUid, providerUid].filter(Boolean)));
      writes.push(
        fsClient.makeSetWrite(
          `payments/${orderId}`,
          {
            customerUid: pending.customerUid,
            customerName: pending.customerName || "Customer",
            providerUid,
            providerName: pending.payeeName || "SmartBuild Partner",
            projectId: pending.projectId || (pending.checkoutType === "MATERIAL" ? "DIRECT_MATERIAL_ORDER" : ""),
            quotationId:
              pending.quotationId || (pending.checkoutType === "MATERIAL" ? "DIRECT_MATERIAL_ORDER" : pending.installmentPlanId || ""),
            description: `${pending.payeeName || "SmartBuild"} - ${pending.orderNumber || orderId}`.slice(0, 300),
            amount: Number(pending.totalAmount || 0),
            paymentMethod: "RAZORPAY_TEST_CHECKOUT",
            orderId,
            transactionRef: razorpayPaymentId || `rzp_failed_${orderId.slice(0, 8)}`,
            razorpayOrderId: razorpayOrderId || pending.razorpayOrderId || "",
            razorpayPaymentId: razorpayPaymentId || "",
            razorpaySignature: razorpaySignature || "",
            signatureVerified: false,
            verificationSource: verificationSource || "BACKEND_FAILED",
            status: "FAILED",
            participantUids: participants,
            createdAt: SERVER_TIMESTAMP_SENTINEL,
            updatedAt: SERVER_TIMESTAMP_SENTINEL,
          },
          { exists: false }
        )
      );
    }
    writes.push(
      fsClient.makePatchWrite(`pending_checkouts/${orderId}`, {
        status: "FAILED",
        razorpayOrderId: razorpayOrderId || pending.razorpayOrderId || "",
        razorpayPaymentId: razorpayPaymentId || "",
        razorpaySignature: razorpaySignature || "",
        failureReason: String(failureReason || "Payment failed in Razorpay Test Mode.").slice(0, 300),
        updatedAt: SERVER_TIMESTAMP_SENTINEL,
      })
    );
    await fsClient.commit(writes);
    return { firestoreUpdated: true };
  }

  function generateMockTransactionId() {
    return `mock_txn_${Date.now()}_${crypto.randomBytes(4).toString("hex")}`;
  }

  async function finalizePaymentInFirestore({
    smartBuildOrderId,
    callerUid,
    razorpayOrderId = "",
    razorpayPaymentLinkId = "",
    razorpayPaymentId = "",
    razorpaySignature = "",
    signatureVerified = false,
    amountPaidPaise,
    paymentMethod,
    verificationSource,
    paymentMode = "RAZORPAY",
    paymentStatus = "SUCCESS",
    mockTransactionId = "",
    pendingOverride = null,
  }) {
    if (!fsClient?.isEnabled) {
      return {
        firestoreUpdated: false,
        firestoreError:
          "Server Firestore credentials (FIREBASE_SERVICE_ACCOUNT_JSON or FIRESTORE_EMULATOR_HOST) are not configured on verifier backend.",
      };
    }

    const pendingSnap =
      pendingOverride ||
      (await findPendingCheckout({
        smartBuildOrderId,
        razorpayOrderId,
        razorpayPaymentLinkId,
      }));
    if (!pendingSnap || !pendingSnap.exists) {
      const err = new Error("SmartBuild checkout session not found in Firestore for verification.");
      err.statusCode = 404;
      throw err;
    }
    const pending = pendingSnap.data;
    const orderId = pending.orderId || pendingSnap.id;

    if (callerUid && pending.customerUid !== callerUid) {
      const err = new Error("Security mismatch: caller UID does not own this checkout session.");
      err.statusCode = 403;
      throw err;
    }

    const expectedPendingPaise = toPaise(pending.totalAmount);
    if (amountPaidPaise < expectedPendingPaise) {
      const err = new Error(
        `Paid amount (${amountPaidPaise} paise) is less than required SmartBuild order total (${expectedPendingPaise} paise).`
      );
      err.statusCode = 400;
      throw err;
    }

    const checkoutType = pending.checkoutType || "QUOTATION";
    const customerUid = pending.customerUid;
    const customerName = String(pending.customerName || "Customer").slice(0, 80);
    const payeeUid = String(pending.payeeUid || "");
    const payeeName = String(pending.payeeName || "SmartBuild Partner").slice(0, 100);
    const participants = Array.from(new Set([customerUid, payeeUid].filter(Boolean)));
    const isMockMode = paymentMode === "MOCK";
    const normalizedMode = isMockMode ? "MOCK" : "RAZORPAY";
    const normalizedPaymentStatus = isMockMode ? "SIMULATED_SUCCESS" : paymentStatus || "SUCCESS";
    const cleanMockTxId = isMockMode ? String(mockTransactionId || generateMockTransactionId()).slice(0, 80) : "";
    const safeTxRef = isMockMode
      ? cleanMockTxId
      : (razorpayPaymentId || `rzp_tx_${orderId.slice(0, 8)}`).slice(0, 80);
    const payMethodUsed = isMockMode
      ? paymentMethod || "MOCK_DEMO"
      : signatureVerified
        ? "RAZORPAY_TEST_CHECKOUT"
        : "RAZORPAY_API";
    const safeSource = String(
      verificationSource || (isMockMode ? "MOCK_DEMO_BACKEND" : "BACKEND_HMAC_AND_API")
    ).slice(0, 80);
    const mockPatchFields = isMockMode
      ? {
          paymentMode: "MOCK",
          paymentStatus: "SIMULATED_SUCCESS",
          mockTransactionId: cleanMockTxId,
        }
      : {
          paymentMode: "RAZORPAY",
          paymentStatus: "SUCCESS",
        };
    const nowIso = new Date().toISOString();
    const nowEpochMs = Date.now();

    const existingPaySnap = await fsClient.getDoc(`payments/${orderId}`);

    if (checkoutType === "MATERIAL") {
      const existingOrderSnap = await fsClient.getDoc(`material_orders/${orderId}`);
      if (existingPaySnap.exists && existingPaySnap.data.status === "SUCCESS" && existingOrderSnap.exists) {
        if (!pending.isSynthetic && pending.status !== "PAID") {
          await fsClient.commit([
            fsClient.makePatchWrite(`pending_checkouts/${orderId}`, {
              status: "PAID",
              transactionRef: existingPaySnap.data.transactionRef || safeTxRef,
              paymentMode: existingPaySnap.data.paymentMode || normalizedMode,
              paymentStatus: existingPaySnap.data.paymentStatus || normalizedPaymentStatus,
              ...(existingPaySnap.data.mockTransactionId
                ? { mockTransactionId: existingPaySnap.data.mockTransactionId }
                : {}),
              ...(razorpayPaymentLinkId ? { razorpayPaymentLinkId } : {}),
              razorpayOrderId,
              razorpayPaymentId,
              razorpaySignature: razorpaySignature || "",
              failureReason: "",
              updatedAt: SERVER_TIMESTAMP_SENTINEL,
            }),
          ]);
        }
        return {
          firestoreUpdated: true,
          alreadyRecovered: true,
          smartBuildOrderId: orderId,
          orderNumber: pending.orderNumber || existingOrderSnap.data.orderNumber,
          checkoutType,
          amountInr: existingOrderSnap.data.totalAmount,
          transactionRef: existingPaySnap.data.transactionRef || safeTxRef,
          mockTransactionId: existingPaySnap.data.mockTransactionId || existingOrderSnap.data.mockTransactionId || "",
          paymentMode: existingPaySnap.data.paymentMode || existingOrderSnap.data.paymentMode || "RAZORPAY",
          paymentStatus: existingPaySnap.data.paymentStatus || existingOrderSnap.data.paymentStatus || "SUCCESS",
          timestampIso: existingPaySnap.updateTime || nowIso,
          timestampEpochMs: nowEpochMs,
        };
      }

      const lines = Array.isArray(pending.lines) ? pending.lines : [];
      if (lines.length === 0) {
        throw new Error("Pending material checkout has no items.");
      }

      const writes = [];
      const aggregatedMaterials = new Map();
      for (const line of lines) {
        const matId = String(line.materialId || "").trim();
        const qty = Number(line.quantity || 0);
        if (!matId || qty <= 0) {
          throw new Error(`Invalid material line for ${line.productName || "material"}.`);
        }
        const prev = aggregatedMaterials.get(matId);
        if (prev) {
          prev.qty += qty;
        } else {
          aggregatedMaterials.set(matId, {
            materialId: matId,
            productName: line.productName || matId,
            qty,
          });
        }
      }
      for (const entry of aggregatedMaterials.values()) {
        const matSnap = await fsClient.getDoc(`materials/${entry.materialId}`);
        if (!matSnap.exists) {
          throw new Error(`${entry.productName || "Material"} is no longer available.`);
        }
        const hasStock = typeof matSnap.data.stockQuantity === "number";
        const currentStock = hasStock ? matSnap.data.stockQuantity : 1000;
        if (currentStock < entry.qty) {
          throw new Error(`Insufficient stock for ${entry.productName || entry.materialId}.`);
        }
        const remainingStock = Math.max(0, currentStock - entry.qty);
        writes.push(
          fsClient.makePatchWrite(
            `materials/${entry.materialId}`,
            {
              stockQuantity: remainingStock,
              available: remainingStock > 0,
              updatedAt: SERVER_TIMESTAMP_SENTINEL,
            },
            matSnap.updateTime ? { updateTime: matSnap.updateTime } : { exists: true }
          )
        );
      }

      const payDescription = `Material Order ${pending.orderNumber} (${lines.length} items)`.slice(0, 300);
      const totalAmount = roundToPaise(pending.totalAmount);
      if (existingPaySnap.exists) {
        writes.push(
          fsClient.makePatchWrite(`payments/${orderId}`, {
            status: "SUCCESS",
            ...mockPatchFields,
            transactionRef: safeTxRef,
            razorpayOrderId,
            razorpayPaymentId,
            razorpaySignature: razorpaySignature || "",
            signatureVerified: Boolean(signatureVerified),
            verificationSource: safeSource,
            paymentMethod: payMethodUsed,
            updatedAt: SERVER_TIMESTAMP_SENTINEL,
          })
        );
      } else {
        writes.push(
          fsClient.makeSetWrite(
            `payments/${orderId}`,
            {
              customerUid,
              customerName,
              providerUid: payeeUid,
              providerName: payeeName,
              projectId: pending.projectId || "DIRECT_MATERIAL_ORDER",
              quotationId: "DIRECT_MATERIAL_ORDER",
              description: payDescription,
              amount: totalAmount,
              paymentMethod: payMethodUsed,
              orderId,
              transactionRef: safeTxRef,
              razorpayOrderId,
              razorpayPaymentId,
              razorpaySignature: razorpaySignature || "",
              signatureVerified: Boolean(signatureVerified),
              verificationSource: safeSource,
              ...mockPatchFields,
              status: "SUCCESS",
              participantUids: participants,
              createdAt: SERVER_TIMESTAMP_SENTINEL,
              updatedAt: SERVER_TIMESTAMP_SENTINEL,
            },
            { exists: false }
          )
        );
      }

      const initialHistory = [
        {
          status: "PAYMENT_CONFIRMED",
          title: isMockMode ? "Payment Confirmed (Demo)" : "Payment Confirmed",
          remarks: isMockMode
            ? `Mock/Demo payment confirmed (${safeTxRef}).`
            : `Verified Razorpay payment (${safeTxRef}).`,
          updatedByUid: customerUid,
          updatedByName: customerName,
          timestampEpochMs: nowEpochMs,
        },
      ];

      writes.push(
        fsClient.makeSetWrite(
          `material_orders/${orderId}`,
          {
            orderNumber: pending.orderNumber,
            customerUid,
            customerName,
            supplierUid: payeeUid,
            supplierName: payeeName,
            projectId: pending.projectId || "",
            projectName: pending.projectName || "",
            deliveryAddress: pending.deliveryAddress || "",
            notes: pending.notes || "",
            items: lines,
            subtotal: Number(pending.subtotal || totalAmount),
            bulkDiscountAmount: Number(pending.bulkDiscountAmount || 0),
            deliveryCharge: Number(pending.deliveryCharge || 0),
            gstAmount: Number(pending.gstAmount || 0),
            totalAmount,
            paymentId: orderId,
            transactionRef: safeTxRef,
            razorpayOrderId,
            razorpayPaymentId,
            razorpaySignature: razorpaySignature || "",
            paymentMode: normalizedMode,
            ...(cleanMockTxId ? { mockTransactionId: cleanMockTxId } : {}),
            paymentStatus: normalizedPaymentStatus,
            orderStatus: "PAYMENT_CONFIRMED",
            estimatedDeliveryDate: "",
            deliveryPartner: "",
            trackingId: "",
            dispatchRemarks: "",
            statusHistory: initialHistory,
            participantUids: participants,
            createdAt: SERVER_TIMESTAMP_SENTINEL,
            updatedAt: SERVER_TIMESTAMP_SENTINEL,
          },
          { exists: false }
        )
      );

      const commission = roundToPaise(totalAmount * 0.05);
      const supplierPayable = roundToPaise(Math.max(0, totalAmount - commission));
      writes.push(
        fsClient.makeSetWrite(
          `settlements/${orderId}`,
          {
            supplierUid: payeeUid,
            supplierName: payeeName,
            orderId,
            paymentId: orderId,
            razorpayPaymentId: razorpayPaymentId || safeTxRef,
            orderAmount: totalAmount,
            platformCommission: commission,
            supplierPayableAmount: supplierPayable,
            settlementStatus: "PENDING",
            settlementDate: "",
            settlementReferenceId: "",
            createdAt: SERVER_TIMESTAMP_SENTINEL,
            updatedAt: SERVER_TIMESTAMP_SENTINEL,
          },
          { exists: false }
        )
      );

      if (!pending.isSynthetic) {
        writes.push(
          fsClient.makePatchWrite(`pending_checkouts/${orderId}`, {
            status: "PAID",
            ...mockPatchFields,
            transactionRef: safeTxRef,
            ...(razorpayPaymentLinkId ? { razorpayPaymentLinkId } : {}),
            razorpayOrderId,
            razorpayPaymentId,
            razorpaySignature: razorpaySignature || "",
            failureReason: "",
            updatedAt: SERVER_TIMESTAMP_SENTINEL,
          })
        );
      }

      const notifIdSup = `notif_sup_${orderId.slice(0, 12)}_${nowEpochMs}`;
      const notifIdCust = `notif_cust_${orderId.slice(0, 12)}_${nowEpochMs}`;
      writes.push(
        fsClient.makeSetWrite(
          `notifications/${notifIdSup}`,
          {
            recipientUid: payeeUid,
            title: isMockMode
              ? `New Demo Material Order ${pending.orderNumber}`
              : `New Paid Material Order ${pending.orderNumber}`,
            body: `${customerName} paid ${formatInr(totalAmount)} for ${lines.length} material item(s). Ready for processing.`,
            category: "ORDER",
            targetId: orderId,
            read: false,
            createdAt: SERVER_TIMESTAMP_SENTINEL,
          },
          { exists: false }
        ),
        fsClient.makeSetWrite(
          `notifications/${notifIdCust}`,
          {
            recipientUid: customerUid,
            title: `Order Confirmed (${pending.orderNumber})`,
            body: isMockMode
              ? `Demo payment confirmed (${safeTxRef}). Track ${payeeName} order in Orders.`
              : `Payment verified (${safeTxRef}). Track dispatch from ${payeeName} in Orders.`,
            category: "ORDER",
            targetId: orderId,
            read: false,
            createdAt: SERVER_TIMESTAMP_SENTINEL,
          },
          { exists: false }
        )
      );

      await fsClient.commit(writes);
      return {
        firestoreUpdated: true,
        alreadyRecovered: false,
        smartBuildOrderId: orderId,
        orderNumber: pending.orderNumber,
        checkoutType,
        amountInr: totalAmount,
        transactionRef: safeTxRef,
        mockTransactionId: cleanMockTxId,
        paymentMode: normalizedMode,
        paymentStatus: normalizedPaymentStatus,
        timestampIso: nowIso,
        timestampEpochMs: nowEpochMs,
      };
    }

    if (checkoutType === "INSTALLMENT") {
      const planId = pending.installmentPlanId || pending.quotationId;
      const instIdx = Number(pending.installmentIndex || 0);
      const planSnap = await fsClient.getDoc(`installment_plans/${planId}`);
      const quoteSnap = await fsClient.getDoc(`quotations/${planId}`);
      if (!planSnap.exists || !quoteSnap.exists) {
        throw new Error("Installment plan or quotation not found in Firestore.");
      }
      const plan = planSnap.data;
      const installments = Array.isArray(plan.installments) ? plan.installments : [];
      const targetInst = installments.find((i) => Number(i.index) === instIdx);
      if (!targetInst) {
        throw new Error(`Installment #${instIdx} not found.`);
      }

      if ((existingPaySnap.exists && existingPaySnap.data.status === "SUCCESS") || targetInst.status === "PAID") {
        let recordedPayData = existingPaySnap.exists ? existingPaySnap.data : null;
        if (!recordedPayData && targetInst.paymentId) {
          const origPaySnap = await fsClient.getDoc(`payments/${targetInst.paymentId}`);
          if (origPaySnap.exists) {
            recordedPayData = origPaySnap.data;
          }
        }
        const resolvedMode = recordedPayData?.paymentMode || plan.paymentMode || "RAZORPAY";
        const resolvedPayStatus =
          recordedPayData?.paymentStatus ||
          plan.paymentStatus ||
          (resolvedMode === "MOCK" ? "SIMULATED_SUCCESS" : "SUCCESS");
        const resolvedTxRef =
          recordedPayData?.transactionRef || targetInst.transactionRef || safeTxRef;
        const resolvedMockTxId =
          recordedPayData?.mockTransactionId ||
          plan.mockTransactionId ||
          (resolvedMode === "MOCK" ? resolvedTxRef : "");

        if (!pending.isSynthetic && pending.status !== "PAID") {
          await fsClient.commit([
            fsClient.makePatchWrite(`pending_checkouts/${orderId}`, {
              status: "PAID",
              transactionRef: resolvedTxRef,
              paymentMode: resolvedMode,
              paymentStatus: resolvedPayStatus,
              ...(resolvedMockTxId ? { mockTransactionId: resolvedMockTxId } : {}),
              ...(razorpayPaymentLinkId ? { razorpayPaymentLinkId } : {}),
              razorpayOrderId,
              razorpayPaymentId,
              razorpaySignature: razorpaySignature || "",
              failureReason: "",
              updatedAt: SERVER_TIMESTAMP_SENTINEL,
            }),
          ]);
        }
        return {
          firestoreUpdated: true,
          alreadyRecovered: true,
          smartBuildOrderId: orderId,
          orderNumber: pending.orderNumber,
          checkoutType,
          amountInr: targetInst.amount,
          transactionRef: resolvedTxRef,
          mockTransactionId: resolvedMockTxId,
          paymentMode: resolvedMode,
          paymentStatus: resolvedPayStatus,
          timestampIso: existingPaySnap.updateTime || planSnap.updateTime || nowIso,
          timestampEpochMs: nowEpochMs,
        };
      }

      const priorUnpaid = installments.some((i) => Number(i.index) < instIdx && i.status !== "PAID");
      if (priorUnpaid) {
        const err = new Error("Previous installment must be paid before this installment.");
        err.statusCode = 400;
        throw err;
      }

      const instAmountPaise = toPaise(targetInst.amount);
      if (amountPaidPaise < instAmountPaise) {
        const err = new Error(`Paid amount (${amountPaidPaise}) is below installment amount (${instAmountPaise}).`);
        err.statusCode = 400;
        throw err;
      }

      const updatedInstallments = installments.map((item) =>
        Number(item.index) === instIdx
          ? {
              ...item,
              status: "PAID",
              paymentId: orderId,
              transactionRef: safeTxRef,
              paidAtEpochMs: nowEpochMs,
            }
          : item
      );
      const newPaidAmount = roundToPaise(
        updatedInstallments.filter((i) => i.status === "PAID").reduce((sum, i) => sum + Number(i.amount || 0), 0)
      );
      const newPaidCount = updatedInstallments.filter((i) => i.status === "PAID").length;
      const allDone = newPaidCount >= updatedInstallments.length;

      const writes = [];
      const payDesc = `${payeeName} - Installment #${instIdx} (${pending.projectName || "Project"})`.slice(0, 300);
      if (existingPaySnap.exists) {
        writes.push(
          fsClient.makePatchWrite(`payments/${orderId}`, {
            status: "SUCCESS",
            ...mockPatchFields,
            transactionRef: safeTxRef,
            razorpayOrderId,
            razorpayPaymentId,
            razorpaySignature: razorpaySignature || "",
            signatureVerified: Boolean(signatureVerified),
            verificationSource: safeSource,
            paymentMethod: payMethodUsed,
            updatedAt: SERVER_TIMESTAMP_SENTINEL,
          })
        );
      } else {
        writes.push(
          fsClient.makeSetWrite(
            `payments/${orderId}`,
            {
              customerUid,
              customerName,
              providerUid: payeeUid,
              providerName: payeeName,
              projectId: pending.projectId || plan.projectId || quoteSnap.data.projectId || "GENERAL_PROJECT",
              quotationId: planId,
              installmentPlanId: planId,
              installmentIndex: instIdx,
              description: payDesc,
              amount: roundToPaise(targetInst.amount),
              paymentMethod: payMethodUsed,
              orderId,
              transactionRef: safeTxRef,
              razorpayOrderId,
              razorpayPaymentId,
              razorpaySignature: razorpaySignature || "",
              signatureVerified: Boolean(signatureVerified),
              verificationSource: safeSource,
              ...mockPatchFields,
              status: "SUCCESS",
              participantUids: participants,
              createdAt: SERVER_TIMESTAMP_SENTINEL,
              updatedAt: SERVER_TIMESTAMP_SENTINEL,
            },
            { exists: false }
          )
        );
      }

      writes.push(
        fsClient.makePatchWrite(
          `installment_plans/${planId}`,
          {
            paidAmount: Math.min(newPaidAmount, Number(plan.totalAmount || newPaidAmount)),
            paidInstallmentsCount: newPaidCount,
            ...mockPatchFields,
            installments: updatedInstallments,
            updatedAt: SERVER_TIMESTAMP_SENTINEL,
          },
          planSnap.updateTime ? { updateTime: planSnap.updateTime } : { exists: true }
        ),
        fsClient.makePatchWrite(
          `quotations/${planId}`,
          {
            paidAmount: Math.min(newPaidAmount, Number(plan.totalAmount || newPaidAmount)),
            paidInstallmentsCount: newPaidCount,
            ...mockPatchFields,
            status: allDone ? "PAID" : "ACCEPTED",
            updatedAt: SERVER_TIMESTAMP_SENTINEL,
          },
          quoteSnap.updateTime ? { updateTime: quoteSnap.updateTime } : { exists: true }
        )
      );
      if (!pending.isSynthetic) {
        writes.push(
          fsClient.makePatchWrite(`pending_checkouts/${orderId}`, {
            status: "PAID",
            ...mockPatchFields,
            transactionRef: safeTxRef,
            ...(razorpayPaymentLinkId ? { razorpayPaymentLinkId } : {}),
            razorpayOrderId,
            razorpayPaymentId,
            razorpaySignature: razorpaySignature || "",
            failureReason: "",
            updatedAt: SERVER_TIMESTAMP_SENTINEL,
          })
        );
      }

      const instAmountInr = roundToPaise(targetInst.amount);
      const notifIdCont = `notif_icont_${orderId.slice(0, 12)}_${nowEpochMs}`;
      const notifIdCust = `notif_icust_${orderId.slice(0, 12)}_${nowEpochMs}`;
      writes.push(
        fsClient.makeSetWrite(
          `notifications/${notifIdCont}`,
          {
            recipientUid: payeeUid,
            title: isMockMode ? `Demo Installment #${instIdx} Received` : `Installment #${instIdx} Received`,
            body: `${customerName} paid ${formatInr(instAmountInr)} for ${pending.projectName || "Project"} (Ref: ${safeTxRef}).`,
            category: "PAYMENT",
            targetId: orderId,
            read: false,
            createdAt: SERVER_TIMESTAMP_SENTINEL,
          },
          { exists: false }
        ),
        fsClient.makeSetWrite(
          `notifications/${notifIdCust}`,
          {
            recipientUid: customerUid,
            title: isMockMode ? `Demo Installment #${instIdx} Confirmed` : `Installment #${instIdx} Confirmed`,
            body: `Payment of ${formatInr(instAmountInr)} to ${payeeName} is confirmed (${safeTxRef}).`,
            category: "PAYMENT",
            targetId: orderId,
            read: false,
            createdAt: SERVER_TIMESTAMP_SENTINEL,
          },
          { exists: false }
        )
      );

      await fsClient.commit(writes);
      return {
        firestoreUpdated: true,
        alreadyRecovered: false,
        smartBuildOrderId: orderId,
        orderNumber: pending.orderNumber,
        checkoutType,
        amountInr: roundToPaise(targetInst.amount),
        transactionRef: safeTxRef,
        mockTransactionId: cleanMockTxId,
        paymentMode: normalizedMode,
        paymentStatus: normalizedPaymentStatus,
        timestampIso: nowIso,
        timestampEpochMs: nowEpochMs,
      };
    }

    // QUOTATION
    const quotationId = pending.quotationId;
    const quoteSnap = await fsClient.getDoc(`quotations/${quotationId}`);
    if (!quoteSnap.exists) {
      const err = new Error("Quotation not found in Firestore.");
      err.statusCode = 404;
      throw err;
    }
    const quote = quoteSnap.data;
    if ((existingPaySnap.exists && existingPaySnap.data.status === "SUCCESS") || quote.status === "PAID") {
      if (!pending.isSynthetic && pending.status !== "PAID") {
        await fsClient.commit([
          fsClient.makePatchWrite(`pending_checkouts/${orderId}`, {
            status: "PAID",
            transactionRef: existingPaySnap.data?.transactionRef || safeTxRef,
            paymentMode: existingPaySnap.data?.paymentMode || normalizedMode,
            paymentStatus: existingPaySnap.data?.paymentStatus || normalizedPaymentStatus,
            ...(existingPaySnap.data?.mockTransactionId
              ? { mockTransactionId: existingPaySnap.data.mockTransactionId }
              : {}),
            ...(razorpayPaymentLinkId ? { razorpayPaymentLinkId } : {}),
            razorpayOrderId,
            razorpayPaymentId,
            razorpaySignature: razorpaySignature || "",
            failureReason: "",
            updatedAt: SERVER_TIMESTAMP_SENTINEL,
          }),
        ]);
      }
      return {
        firestoreUpdated: true,
        alreadyRecovered: true,
        smartBuildOrderId: orderId,
        orderNumber: pending.orderNumber,
        checkoutType,
        amountInr: roundToPaise(quote.quotedPrice),
        transactionRef: existingPaySnap.data?.transactionRef || safeTxRef,
        mockTransactionId: existingPaySnap.data?.mockTransactionId || "",
        paymentMode: existingPaySnap.data?.paymentMode || "RAZORPAY",
        paymentStatus: existingPaySnap.data?.paymentStatus || "SUCCESS",
        timestampIso: existingPaySnap.updateTime || nowIso,
        timestampEpochMs: nowEpochMs,
      };
    }

    if (quote.status !== "ACCEPTED") {
      const err = new Error("Only accepted quotations can be paid.");
      err.statusCode = 400;
      throw err;
    }

    const planSnap = await fsClient.getDoc(`installment_plans/${quotationId}`);
    if (planSnap.exists && Number(planSnap.data?.paidAmount || 0) > 0) {
      const err = new Error(
        "Installments have already started for this quotation. Please pay via your installment schedule."
      );
      err.statusCode = 400;
      throw err;
    }

    const quotePaise = toPaise(quote.quotedPrice);
    if (amountPaidPaise < quotePaise) {
      const err = new Error(`Paid amount (${amountPaidPaise}) is below quotation price (${quotePaise}).`);
      err.statusCode = 400;
      throw err;
    }

    const paidAmount = roundToPaise(quote.quotedPrice);
    const payDesc = `${payeeName} - ${pending.projectName || quote.projectName || "Project"}`.slice(0, 300);
    const writes = [];
    if (existingPaySnap.exists) {
      writes.push(
        fsClient.makePatchWrite(`payments/${orderId}`, {
          status: "SUCCESS",
          ...mockPatchFields,
          transactionRef: safeTxRef,
          razorpayOrderId,
          razorpayPaymentId,
          razorpaySignature: razorpaySignature || "",
          signatureVerified: Boolean(signatureVerified),
          verificationSource: safeSource,
          paymentMethod: payMethodUsed,
          updatedAt: SERVER_TIMESTAMP_SENTINEL,
        })
      );
    } else {
      writes.push(
        fsClient.makeSetWrite(
          `payments/${orderId}`,
          {
            customerUid,
            customerName,
            providerUid: payeeUid,
            providerName: payeeName,
            projectId: pending.projectId || quote.projectId || "GENERAL_PROJECT",
            quotationId,
            description: payDesc,
            amount: paidAmount,
            paymentMethod: payMethodUsed,
            orderId,
            transactionRef: safeTxRef,
            razorpayOrderId,
            razorpayPaymentId,
            razorpaySignature: razorpaySignature || "",
            signatureVerified: Boolean(signatureVerified),
            verificationSource: safeSource,
            ...mockPatchFields,
            status: "SUCCESS",
            participantUids: participants,
            createdAt: SERVER_TIMESTAMP_SENTINEL,
            updatedAt: SERVER_TIMESTAMP_SENTINEL,
          },
          { exists: false }
        )
      );
    }
    writes.push(
      fsClient.makePatchWrite(
        `quotations/${quotationId}`,
        {
          status: "PAID",
          paidAmount,
          paidInstallmentsCount: Math.max(1, Math.min(3, Number(quote.installmentCount || 1))),
          ...mockPatchFields,
          updatedAt: SERVER_TIMESTAMP_SENTINEL,
        },
        quoteSnap.updateTime ? { updateTime: quoteSnap.updateTime } : { exists: true }
      )
    );
    if (!pending.isSynthetic) {
      writes.push(
        fsClient.makePatchWrite(`pending_checkouts/${orderId}`, {
          status: "PAID",
          ...mockPatchFields,
          transactionRef: safeTxRef,
          ...(razorpayPaymentLinkId ? { razorpayPaymentLinkId } : {}),
          razorpayOrderId,
          razorpayPaymentId,
          razorpaySignature: razorpaySignature || "",
          failureReason: "",
          updatedAt: SERVER_TIMESTAMP_SENTINEL,
        })
      );
    }

    const notifIdProv = `notif_qprov_${orderId.slice(0, 12)}_${nowEpochMs}`;
    const notifIdCust = `notif_qcust_${orderId.slice(0, 12)}_${nowEpochMs}`;
    writes.push(
      fsClient.makeSetWrite(
        `notifications/${notifIdProv}`,
        {
          recipientUid: payeeUid,
          title: isMockMode ? "Demo Payment Received" : "Payment Received",
          body: `${isMockMode ? "Mock/Demo" : "Verified"} payment of ${formatInr(paidAmount)} from ${customerName} for ${quote.projectName || "Project"} (Ref: ${safeTxRef}).`,
          category: "PAYMENT",
          targetId: orderId,
          read: false,
          createdAt: SERVER_TIMESTAMP_SENTINEL,
        },
        { exists: false }
      ),
      fsClient.makeSetWrite(
        `notifications/${notifIdCust}`,
        {
          recipientUid: customerUid,
          title: isMockMode ? "Demo Payment Confirmed" : "Payment Confirmed",
          body: `Receipt ${pending.orderNumber || orderId} for ${formatInr(paidAmount)} to ${payeeName} is confirmed.`,
          category: "PAYMENT",
          targetId: orderId,
          read: false,
          createdAt: SERVER_TIMESTAMP_SENTINEL,
        },
        { exists: false }
      )
    );

    await fsClient.commit(writes);
    return {
      firestoreUpdated: true,
      alreadyRecovered: false,
      smartBuildOrderId: orderId,
      orderNumber: pending.orderNumber,
      checkoutType,
      amountInr: paidAmount,
      transactionRef: safeTxRef,
      mockTransactionId: cleanMockTxId,
      paymentMode: normalizedMode,
      paymentStatus: normalizedPaymentStatus,
      timestampIso: nowIso,
      timestampEpochMs: nowEpochMs,
    };
  }

  async function resolveAuthoritativeAmountPaise(pendingSnap) {
    const pending = pendingSnap.data;
    const checkoutType = pending.checkoutType || "QUOTATION";
    if (checkoutType === "INSTALLMENT") {
      const planId = pending.installmentPlanId || pending.quotationId;
      const instIdx = Number(pending.installmentIndex || 0);
      const planSnap = await fsClient.getDoc(`installment_plans/${planId}`);
      if (!planSnap.exists) {
        const err = new Error("Installment plan not found in Firestore.");
        err.statusCode = 404;
        throw err;
      }
      const targetInst = (planSnap.data.installments || []).find((i) => Number(i.index) === instIdx);
      if (!targetInst) {
        const err = new Error(`Installment #${instIdx} not found.`);
        err.statusCode = 404;
        throw err;
      }
      return toPaise(targetInst.amount);
    }
    if (checkoutType === "QUOTATION") {
      const quoteSnap = await fsClient.getDoc(`quotations/${pending.quotationId}`);
      if (!quoteSnap.exists) {
        const err = new Error("Quotation not found in Firestore.");
        err.statusCode = 404;
        throw err;
      }
      return toPaise(quoteSnap.data.quotedPrice);
    }
    return toPaise(pending.totalAmount);
  }

  async function resolveMockCheckoutSession(orderId, requestedInstallmentIndex = 0) {
    const pendingSnap = await fsClient.getDoc(`pending_checkouts/${orderId}`);
    if (pendingSnap.exists) {
      return pendingSnap;
    }

    const matOrderSnap = await fsClient.getDoc(`material_orders/${orderId}`);
    if (matOrderSnap.exists) {
      const mo = matOrderSnap.data;
      return {
        exists: true,
        id: orderId,
        data: {
          isSynthetic: true,
          checkoutType: "MATERIAL",
          orderId,
          orderNumber: mo.orderNumber || orderId,
          customerUid: mo.customerUid,
          customerName: mo.customerName,
          payeeUid: mo.supplierUid,
          payeeName: mo.supplierName,
          projectId: mo.projectId || "",
          projectName: mo.projectName || "",
          deliveryAddress: mo.deliveryAddress || "",
          notes: mo.notes || "",
          lines: Array.isArray(mo.items) ? mo.items : [],
          subtotal: mo.subtotal || mo.totalAmount,
          bulkDiscountAmount: mo.bulkDiscountAmount || 0,
          deliveryCharge: mo.deliveryCharge || 0,
          gstAmount: mo.gstAmount || 0,
          totalAmount: mo.totalAmount || 0,
          status: mo.paymentStatus === "SUCCESS" || mo.paymentStatus === "SIMULATED_SUCCESS" ? "PAID" : "PENDING",
        },
      };
    }

    const planSnap = await fsClient.getDoc(`installment_plans/${orderId}`);
    if (planSnap.exists) {
      const plan = planSnap.data;
      const installments = Array.isArray(plan.installments) ? plan.installments : [];
      const targetInst =
        (requestedInstallmentIndex > 0
          ? installments.find((i) => Number(i.index) === Number(requestedInstallmentIndex))
          : installments.find((i) => i.status !== "PAID")) || installments[installments.length - 1];
      if (!targetInst) {
        const err = new Error(`No installment found for plan ${orderId}.`);
        err.statusCode = 404;
        throw err;
      }
      return {
        exists: true,
        id: orderId,
        data: {
          isSynthetic: true,
          checkoutType: "INSTALLMENT",
          orderId,
          orderNumber: `SB-INST-${targetInst.index}`,
          customerUid: plan.customerUid,
          customerName: plan.customerName,
          payeeUid: plan.contractorUid,
          payeeName: plan.contractorName,
          projectId: plan.projectId || "",
          projectName: plan.projectName || "",
          quotationId: plan.quotationId || orderId,
          installmentPlanId: plan.quotationId || orderId,
          installmentIndex: Number(targetInst.index),
          installmentTitle: targetInst.title || "",
          totalAmount: Number(targetInst.amount || 0),
          status: targetInst.status === "PAID" ? "PAID" : "PENDING",
        },
      };
    }

    const quoteSnap = await fsClient.getDoc(`quotations/${orderId}`);
    if (quoteSnap.exists) {
      const q = quoteSnap.data;
      return {
        exists: true,
        id: orderId,
        data: {
          isSynthetic: true,
          checkoutType: "QUOTATION",
          orderId,
          orderNumber: `SB-QOT-${orderId.slice(0, 6).toUpperCase()}`,
          customerUid: q.customerUid,
          customerName: q.customerName,
          payeeUid: q.providerUid,
          payeeName: q.providerName,
          projectId: q.projectId || "",
          projectName: q.projectName || "",
          quotationId: orderId,
          totalAmount: Number(q.quotedPrice || 0),
          status: q.status === "PAID" ? "PAID" : "PENDING",
        },
      };
    }

    const err = new Error(`Order '${orderId}' was not found in Firestore.`);
    err.statusCode = 404;
    throw err;
  }

  return http.createServer(async (req, res) => {
    try {
      const proto = req.headers["x-forwarded-proto"] || "http";
      const hostHeader = req.headers["x-forwarded-host"] || req.headers.host || `127.0.0.1:${PORT}`;
      const origin = `${proto}://${hostHeader}`;
      const url = new URL(req.url || "/", origin);

      if (req.method === "OPTIONS") {
        res.writeHead(204, {
          "Access-Control-Allow-Origin": "*",
          "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
          "Access-Control-Allow-Headers": "Content-Type, Authorization, x-razorpay-signature",
          "Cache-Control": "no-store",
        });
        return res.end();
      }

      const normalizedPath = url.pathname.length > 1 ? url.pathname.replace(/\/+$/, "") : url.pathname;
      if (req.method === "GET" && normalizedPath === "/health") {
        const liveBlocked = isLiveKey(keyId);
        const testModeReady = !liveBlocked && isTestKey(keyId);
        return sendJson(res, 200, {
          ok: !liveBlocked,
          status: liveBlocked ? "LIVE_BLOCKED" : "RUNNING",
          razorpayTestMode: Boolean(testModeReady),
          mockPaymentsEnabled: Boolean(mockPaymentsEnabled),
          mode: liveBlocked ? "LIVE_BLOCKED" : testModeReady ? "TEST" : "UNCONFIGURED",
          port: PORT,
          host: HOST,
          plan: "FREE_SELF_HOSTED",
          keyConfigured: Boolean(keyId && keyId.trim()) && Boolean(keySecret && keySecret.trim()),
          webhookConfigured: Boolean(webhookSecret && webhookSecret.trim()),
          firestoreAdminConfigured: Boolean(fsClient?.isEnabled),
          firestoreAuthMode: fsClient?.authMode || (fsClient?.isEnabled ? "configured" : "none"),
          firebaseProjectId,
          firestoreDatabaseId,
          timestamp: new Date().toISOString(),
        });
      }

      if (req.method === "POST" && url.pathname === "/api/payments/mock-success") {
        if (!mockPaymentsEnabled) {
          return sendJson(res, 403, {
            success: false,
            verified: false,
            status: "DISABLED",
            error: "Mock demo payments are disabled in production mode.",
          });
        }

        let caller = null;
        if (fsClient?.isEnabled) {
          const hasBearer = String(req.headers.authorization || "").startsWith("Bearer ");
          if (hasBearer) {
            caller = await authenticateCaller(req);
            if (!caller) {
              return sendJson(res, 401, {
                success: false,
                verified: false,
                status: "ERROR",
                error: "Invalid Firebase Auth token.",
              });
            }
          } else if (!allowUnauthMockInDev) {
            return sendJson(res, 401, {
              success: false,
              verified: false,
              status: "ERROR",
              error: "Firebase Auth token required.",
            });
          }
        }

        const { json } = await readJsonBody(req);
        const orderId = String(json.orderId || json.smartBuildOrderId || "").trim();
        if (!orderId || !/^[a-zA-Z0-9_-]{1,128}$/.test(orderId)) {
          return sendJson(res, 400, {
            success: false,
            verified: false,
            status: "INVALID_ORDER_ID",
            error: "A valid SmartBuild orderId is required.",
          });
        }
        if (!fsClient?.isEnabled) {
          return sendJson(res, 503, {
            success: false,
            verified: false,
            firestoreUpdated: false,
            status: "FIRESTORE_UNAVAILABLE",
            error:
              "Firestore is not configured on backend (set FIRESTORE_EMULATOR_HOST or FIREBASE_SERVICE_ACCOUNT_JSON).",
          });
        }

        const requestedInstIndex = Number(json.installmentIndex || 0);
        const resolvedPending = await resolveMockCheckoutSession(orderId, requestedInstIndex);
        if (caller && resolvedPending.data.customerUid !== caller.uid) {
          return sendJson(res, 403, {
            success: false,
            verified: false,
            status: "FORBIDDEN",
            error: "Security mismatch: caller UID does not own this order.",
          });
        }
        if (
          resolvedPending.data.checkoutType === "INSTALLMENT" &&
          requestedInstIndex > 0 &&
          Number(resolvedPending.data.installmentIndex || 0) !== requestedInstIndex
        ) {
          return sendJson(res, 400, {
            success: false,
            verified: false,
            status: "INSTALLMENT_MISMATCH",
            error: `Checkout session is bound to installment #${resolvedPending.data.installmentIndex}, not #${requestedInstIndex}.`,
          });
        }

        const authoritativePaise = await resolveAuthoritativeAmountPaise(resolvedPending);
        if (!Number.isInteger(authoritativePaise) || authoritativePaise <= 0) {
          return sendJson(res, 400, {
            success: false,
            verified: false,
            status: "INVALID_AMOUNT",
            error: "Authoritative payable amount must be positive.",
          });
        }

        const generatedMockTxnId = generateMockTransactionId();
        const outcome = await finalizePaymentInFirestore({
          smartBuildOrderId: orderId,
          callerUid: caller?.uid || null,
          signatureVerified: false,
          amountPaidPaise: authoritativePaise,
          paymentMethod: "MOCK_DEMO",
          verificationSource: "MOCK_DEMO_BACKEND",
          paymentMode: "MOCK",
          paymentStatus: "SIMULATED_SUCCESS",
          mockTransactionId: generatedMockTxnId,
          pendingOverride: resolvedPending,
        });

        const txId = outcome.mockTransactionId || outcome.transactionRef || generatedMockTxnId;
        const resolvedAmountInr = roundToPaise(outcome.amountInr ?? authoritativePaise / 100);
        const alreadyProcessed = Boolean(outcome.alreadyRecovered);

        return sendJson(res, 200, {
          success: true,
          verified: true,
          orderId: outcome.smartBuildOrderId || orderId,
          smartBuildOrderId: outcome.smartBuildOrderId || orderId,
          orderNumber: outcome.orderNumber || resolvedPending.data.orderNumber || orderId,
          checkoutType: outcome.checkoutType || resolvedPending.data.checkoutType || "QUOTATION",
          amountInr: resolvedAmountInr,
          amountPaise: toPaise(resolvedAmountInr),
          mockTransactionId: txId,
          transactionRef: outcome.transactionRef || txId,
          paymentMode: outcome.paymentMode || "MOCK",
          paymentStatus: outcome.paymentStatus || "SIMULATED_SUCCESS",
          status: outcome.paymentStatus || "SIMULATED_SUCCESS",
          timestampIso: outcome.timestampIso || new Date().toISOString(),
          timestampEpochMs: outcome.timestampEpochMs || Date.now(),
          firestoreUpdated: Boolean(outcome.firestoreUpdated),
          alreadyProcessed,
          duplicatePrevented: alreadyProcessed,
          message: alreadyProcessed
            ? `Order ${outcome.orderNumber || orderId} was already paid (${txId}). Duplicate prevented.`
            : `Demo payment confirmed for Order ${outcome.orderNumber || orderId} (${txId}).`,
        });
      }

      if (req.method === "GET" && url.pathname === "/api/payments/status") {
        let caller = null;
        if (fsClient?.isEnabled) {
          const hasBearer = String(req.headers.authorization || "").startsWith("Bearer ");
          if (hasBearer) {
            caller = await authenticateCaller(req);
            if (!caller) {
              return sendJson(res, 401, {
                success: false,
                error: "Invalid Firebase Auth token.",
              });
            }
          } else if (!allowUnauthMockInDev) {
            return sendJson(res, 401, {
              success: false,
              error: "Firebase Auth token required.",
            });
          }
        }

        const orderId = String(url.searchParams.get("orderId") || url.searchParams.get("smartBuildOrderId") || "").trim();
        if (!orderId || !/^[a-zA-Z0-9_-]{1,128}$/.test(orderId)) {
          return sendJson(res, 400, { success: false, error: "Valid orderId query parameter is required." });
        }
        if (!fsClient?.isEnabled) {
          return sendJson(res, 503, { success: false, error: "Firestore is not configured on backend." });
        }

        const [paySnap, pendingSnap, matOrderSnap, quoteSnap] = await Promise.all([
          fsClient.getDoc(`payments/${orderId}`),
          fsClient.getDoc(`pending_checkouts/${orderId}`),
          fsClient.getDoc(`material_orders/${orderId}`),
          fsClient.getDoc(`quotations/${orderId}`),
        ]);

        const ownerUid =
          paySnap.data?.customerUid ||
          pendingSnap.data?.customerUid ||
          matOrderSnap.data?.customerUid ||
          quoteSnap.data?.customerUid ||
          "";
        if (!ownerUid && !paySnap.exists && !pendingSnap.exists && !matOrderSnap.exists && !quoteSnap.exists) {
          return sendJson(res, 404, { success: false, error: `Order '${orderId}' not found.` });
        }
        if (caller && ownerUid && ownerUid !== caller.uid) {
          return sendJson(res, 403, { success: false, error: "Forbidden." });
        }

        const pay = paySnap.data || {};
        const pending = pendingSnap.data || {};
        const mat = matOrderSnap.data || {};
        const quote = quoteSnap.data || {};
        const resolvedPaymentStatus =
          pay.paymentStatus || mat.paymentStatus || pending.paymentStatus || pay.status || pending.status || "PENDING";
        const resolvedMode = pay.paymentMode || mat.paymentMode || pending.paymentMode || "";
        const resolvedMockTx = pay.mockTransactionId || mat.mockTransactionId || pending.mockTransactionId || "";
        const resolvedTxRef = pay.transactionRef || mat.transactionRef || pending.transactionRef || resolvedMockTx;
        const resolvedAmountInr = Number(
          pay.amount ?? mat.totalAmount ?? pending.totalAmount ?? quote.quotedPrice ?? 0
        );

        return sendJson(res, 200, {
          success: pay.status === "SUCCESS" || resolvedPaymentStatus === "SIMULATED_SUCCESS",
          verified: pay.status === "SUCCESS" || resolvedPaymentStatus === "SIMULATED_SUCCESS",
          orderId,
          orderNumber: mat.orderNumber || pending.orderNumber || orderId,
          checkoutType: pending.checkoutType || (matOrderSnap.exists ? "MATERIAL" : quoteSnap.exists ? "QUOTATION" : "PAYMENT"),
          amountInr: roundToPaise(resolvedAmountInr),
          amountPaise: toPaise(resolvedAmountInr),
          paymentMode: resolvedMode,
          paymentStatus: resolvedPaymentStatus,
          status: pay.status || pending.status || resolvedPaymentStatus,
          orderStatus: mat.orderStatus || quote.status || pending.status || "",
          mockTransactionId: resolvedMockTx,
          transactionRef: resolvedTxRef,
          timestampIso: paySnap.updateTime || matOrderSnap.updateTime || pendingSnap.updateTime || new Date().toISOString(),
        });
      }

      if (req.method === "GET" && url.pathname === "/checkout") {
        const cleanKey = keyId.trim();
        if (isLiveKey(cleanKey)) {
          return sendHtml(
            res,
            403,
            "<h1>Live Mode Blocked</h1><p>SmartBuild permits Razorpay Test Mode (rzp_test_*) only.</p>"
          );
        }
        const rzpOrderId = String(url.searchParams.get("razorpayOrderId") || "").trim();
        if (!rzpOrderId || !rzpOrderId.startsWith("order_")) {
          return sendHtml(
            res,
            400,
            "<h1>Invalid Checkout Link</h1><p>A valid Razorpay order ID (order_*) is required.</p>"
          );
        }
        const sbOrderId = String(url.searchParams.get("smartBuildOrderId") || "").trim();
        let order;
        try {
          order = await rzpRequest("GET", `/orders/${encodeURIComponent(rzpOrderId)}`);
        } catch (err) {
          const errMessage = err?.message || "Could not load Razorpay Test Mode order.";
          const failDeepLink = buildSmartBuildCallbackUrl({
            status: "failed",
            razorpay_order_id: rzpOrderId,
            error_code: "CHECKOUT_LOAD_FAILED",
            error_description: errMessage,
            smartbuild_order_id: sbOrderId,
          });
          return sendHtml(
            res,
            Number(err?.statusCode) >= 400 ? Number(err.statusCode) : 502,
            renderCallbackRedirectHtml(
              failDeepLink,
              "Unable to Open Razorpay Checkout",
              errMessage
            )
          );
        }
        const html = renderHostedCheckoutHtml({
          keyId: cleanKey,
          order,
          smartBuildOrderId: sbOrderId,
          orderNumber: String(url.searchParams.get("orderNumber") || ""),
          title: String(url.searchParams.get("title") || ""),
          payeeName: String(url.searchParams.get("payeeName") || ""),
          installmentIndex: String(url.searchParams.get("installmentIndex") || ""),
          customerName: String(url.searchParams.get("customerName") || ""),
          customerEmail: String(url.searchParams.get("customerEmail") || ""),
          customerPhone: String(url.searchParams.get("customerPhone") || ""),
          callbackOrigin: origin,
        });
        return sendHtml(res, 200, html);
      }

      if ((req.method === "POST" || req.method === "GET") && url.pathname === "/checkout/callback") {
        let params = {};
        if (req.method === "POST") {
          const raw = await readRawBody(req);
          params = parseFormBody(raw);
        } else {
          for (const [k, v] of url.searchParams.entries()) {
            params[k] = v;
          }
        }
        const rzpPaymentId = String(params.razorpay_payment_id || "").trim();
        const rzpOrderId = String(params.razorpay_order_id || params["error[metadata][order_id]"] || "").trim();
        const rzpLinkId = String(params.razorpay_payment_link_id || "").trim();
        const rzpLinkRefId = String(params.razorpay_payment_link_reference_id || "").trim();
        const rzpLinkStatus = String(params.razorpay_payment_link_status || "").trim();
        const rzpSig = String(params.razorpay_signature || "").trim();
        const errCode = String(params["error[code]"] || params.error_code || "").trim();
        const errDesc = String(params["error[description]"] || params.error_description || "").trim();

        const sbOrderId = String(params.smartbuild_order_id || url.searchParams.get("smartbuild_order_id") || "").trim();
        const isOrderSuccess = Boolean(rzpPaymentId && rzpOrderId && rzpSig);
        const isPaymentLinkSuccess = Boolean(
          rzpPaymentId &&
            rzpLinkId &&
            rzpSig &&
            (!rzpLinkStatus || rzpLinkStatus.toLowerCase() === "paid")
        );
        const isSuccessPayload = isOrderSuccess || isPaymentLinkSuccess;
        const normalizedFailureStatus =
          rzpLinkStatus && ["cancelled", "expired"].includes(rzpLinkStatus.toLowerCase())
            ? rzpLinkStatus.toLowerCase()
            : "failed";
        const deepLink = buildSmartBuildCallbackUrl(
          isSuccessPayload
            ? {
                status: "success",
                razorpay_payment_id: rzpPaymentId,
                razorpay_order_id: rzpOrderId,
                razorpay_payment_link_id: rzpLinkId,
                razorpay_payment_link_reference_id: rzpLinkRefId,
                razorpay_payment_link_status: rzpLinkStatus || (rzpLinkId ? "paid" : ""),
                razorpay_signature: rzpSig,
                smartbuild_order_id: sbOrderId,
              }
            : {
                status: normalizedFailureStatus,
                razorpay_order_id: rzpOrderId,
                razorpay_payment_id: rzpPaymentId,
                razorpay_payment_link_id: rzpLinkId,
                razorpay_payment_link_reference_id: rzpLinkRefId,
                razorpay_payment_link_status: rzpLinkStatus,
                error_code: errCode || (rzpLinkStatus ? `PAYMENT_LINK_${rzpLinkStatus.toUpperCase()}` : "PAYMENT_FAILED"),
                error_description: errDesc || "Payment was not completed.",
                smartbuild_order_id: sbOrderId,
              }
        );
        return sendHtml(
          res,
          200,
          renderCallbackRedirectHtml(
            deepLink,
            isSuccessPayload ? "Payment Submitted" : "Returning to SmartBuild",
            isSuccessPayload
              ? "Returning to SmartBuild to verify your Razorpay Test Mode payment..."
              : errDesc || "Returning to your SmartBuild order screen..."
          )
        );
      }

      if (req.method === "POST" && url.pathname === "/api/razorpay/payment-links") {
        if (isLiveKey(keyId)) {
          return sendJson(res, 403, {
            error: "Live Mode Razorpay keys (rzp_live_*) are blocked. SmartBuild permits Test Mode (rzp_test_*) only.",
          });
        }
        let caller = null;
        if (fsClient?.isEnabled) {
          caller = await authenticateCaller(req);
          if (!caller) {
            return sendJson(res, 401, { error: "Valid Firebase Auth ID token required." });
          }
        }
        const { json } = await readJsonBody(req);
        const requestedAmountPaise = Number(json.amountPaise || 0);
        const smartBuildOrderId = String(json.orderId || json.smartBuildOrderId || "").trim();
        const rawReceipt = String(json.referenceId || json.receipt || json.orderNumber || smartBuildOrderId || "").trim();

        let finalAmountPaise = requestedAmountPaise;
        let pendingSnap = null;
        if (fsClient?.isEnabled && smartBuildOrderId && /^[a-zA-Z0-9_-]{1,128}$/.test(smartBuildOrderId)) {
          pendingSnap = await fsClient.getDoc(`pending_checkouts/${smartBuildOrderId}`);
          if (pendingSnap?.exists) {
            if (caller && pendingSnap.data.customerUid && pendingSnap.data.customerUid !== caller.uid) {
              return sendJson(res, 403, { error: "Security mismatch: caller UID does not own this checkout session." });
            }
            if (pendingSnap.data.status === "PAID") {
              return sendJson(res, 409, { error: "This order has already been paid." });
            }
            if (pendingSnap.data.checkoutType === "INSTALLMENT") {
              const planId = pendingSnap.data.installmentPlanId || pendingSnap.data.quotationId;
              const instIdx = Number(pendingSnap.data.installmentIndex || 0);
              const planSnap = await fsClient.getDoc(`installment_plans/${planId}`);
              if (!planSnap.exists) {
                return sendJson(res, 404, { error: "Installment plan not found in Firestore." });
              }
              const installments = Array.isArray(planSnap.data.installments) ? planSnap.data.installments : [];
              const targetInst = installments.find((i) => Number(i.index) === instIdx);
              if (!targetInst) {
                return sendJson(res, 404, { error: `Installment #${instIdx} not found.` });
              }
              if (targetInst.status === "PAID") {
                return sendJson(res, 409, { error: `Installment #${instIdx} has already been paid.` });
              }
              if (installments.some((i) => Number(i.index) < instIdx && i.status !== "PAID")) {
                return sendJson(res, 400, { error: "Previous installment must be paid before this installment." });
              }
            } else if (pendingSnap.data.checkoutType === "QUOTATION" && pendingSnap.data.quotationId) {
              const quoteSnap = await fsClient.getDoc(`quotations/${pendingSnap.data.quotationId}`);
              if (!quoteSnap.exists) {
                return sendJson(res, 404, { error: "Quotation not found in Firestore." });
              }
              if (quoteSnap.data.status === "PAID") {
                return sendJson(res, 409, { error: "This quotation has already been paid." });
              }
              if (quoteSnap.data.status !== "ACCEPTED") {
                return sendJson(res, 400, { error: "Only accepted quotations can be paid." });
              }
              const planSnap = await fsClient.getDoc(`installment_plans/${pendingSnap.data.quotationId}`);
              if (planSnap.exists && Number(planSnap.data?.paidAmount || 0) > 0) {
                return sendJson(res, 400, { error: "Installments have already started for this quotation." });
              }
            }
            const authoritativePaise = await resolveAuthoritativeAmountPaise(pendingSnap);
            if (Number.isSafeInteger(authoritativePaise) && authoritativePaise >= 100) {
              finalAmountPaise = authoritativePaise;
            }
          }
        }

        if (!Number.isSafeInteger(finalAmountPaise) || finalAmountPaise < 100) {
          return sendJson(res, 400, { error: "amountPaise must be a safe integer >= 100" });
        }

        const safeOrderNum =
          String(json.orderNumber || pendingSnap?.data?.orderNumber || rawReceipt || smartBuildOrderId || "SB-ORDER")
            .trim()
            .slice(0, 40);
        const cleanRefBase = (rawReceipt || safeOrderNum || smartBuildOrderId || `SB${Date.now()}`)
          .replace(/[^a-zA-Z0-9_-]/g, "")
          .slice(0, 40);
        const referenceId = cleanRefBase || `SB${Date.now()}`.slice(0, 40);
        const nowSec = Math.floor(Date.now() / 1000);
        const expireBy = nowSec + 25 * 60; // Razorpay requires >= 15 min in the future
        const customerName = String(json.customerName || pendingSnap?.data?.customerName || "").trim().slice(0, 80);
        const customerEmail = sanitizeCustomerEmail(json.customerEmail || caller?.email || "");
        const customerPhone = sanitizeCustomerPhone(json.customerPhone || "");
        const description = String(
          json.description || `SmartBuild Order ${safeOrderNum} (${pendingSnap?.data?.payeeName || json.payeeName || "SmartBuild"})`
        )
          .trim()
          .slice(0, 200);
        const callbackUrl = `${origin}/checkout/callback${
          smartBuildOrderId ? `?smartbuild_order_id=${encodeURIComponent(smartBuildOrderId)}` : ""
        }`;

        let link = null;
        const existingPlinkId = String(pendingSnap?.data?.razorpayPaymentLinkId || "").trim();
        if (existingPlinkId.startsWith("plink_")) {
          try {
            const candidate = await rzpRequest("GET", `/payment_links/${encodeURIComponent(existingPlinkId)}`);
            if (
              candidate &&
              String(candidate.status || "").toLowerCase() === "created" &&
              Number(candidate.amount || 0) === finalAmountPaise &&
              candidate.short_url &&
              (!candidate.expire_by || Number(candidate.expire_by) > nowSec + 120)
            ) {
              link = candidate;
            }
          } catch (_) {}
        }

        if (!link) {
          const customerPayload = {
            ...(customerName ? { name: customerName } : {}),
            ...(customerEmail ? { email: customerEmail } : {}),
            ...(customerPhone ? { contact: customerPhone } : {}),
          };
          const notesPayload = {
            ...(typeof json.notes === "object" && json.notes ? json.notes : {}),
            smartbuild_order_id: smartBuildOrderId,
            smartbuild_order_number: safeOrderNum,
            payee_name: String(json.payeeName || pendingSnap?.data?.payeeName || "").slice(0, 80),
            payee_uid: String(pendingSnap?.data?.payeeUid || "").slice(0, 80),
            checkout_type: String(pendingSnap?.data?.checkoutType || json.checkoutType || "").slice(0, 32),
            platform: "SmartBuild",
          };
          link = await rzpRequest("POST", "/payment_links", {
            amount: finalAmountPaise,
            currency: "INR",
            accept_partial: false,
            reference_id: referenceId,
            description,
            ...(Object.keys(customerPayload).length > 0 ? { customer: customerPayload } : {}),
            notify: {
              sms: Boolean(customerPhone),
              email: Boolean(customerEmail),
            },
            reminder_enable: true,
            expire_by: expireBy,
            callback_url: callbackUrl,
            callback_method: "get",
            notes: notesPayload,
          });
        }

        const resolvedLinkUrl = String(link.short_url || "").trim();
        let qrCodeId = String(pendingSnap?.data?.razorpayQrId || "").trim();
        let qrImageUrl = String(pendingSnap?.data?.razorpayQrImageUrl || "").trim();
        if (!qrCodeId && finalAmountPaise <= 10000000 && json.includeQr !== false) {
          try {
            const qrResp = await rzpRequest("POST", "/payments/qr_codes", {
              type: "upi_qr",
              name: `SmartBuild ${safeOrderNum}`.slice(0, 80),
              usage: "single_use",
              fixed_amount: true,
              payment_amount: finalAmountPaise,
              description: description.slice(0, 120),
              close_by: expireBy,
              notes: {
                smartbuild_order_id: smartBuildOrderId,
                payment_link_id: String(link.id || ""),
              },
            });
            if (qrResp && qrResp.id) {
              qrCodeId = String(qrResp.id);
              qrImageUrl = String(qrResp.image_url || "");
            }
          } catch (_) {
            // Optional UPI QR creation must never block Payment Link checkout
          }
        }

        const linkOrderId = String(link.order_id || pendingSnap?.data?.razorpayOrderId || "").trim();
        if (fsClient?.isEnabled && pendingSnap?.exists && pendingSnap.data.status === "PENDING") {
          await fsClient
            .commit([
              fsClient.makePatchWrite(`pending_checkouts/${smartBuildOrderId}`, {
                razorpayPaymentLinkId: String(link.id || "").slice(0, 128),
                ...(linkOrderId ? { razorpayOrderId: linkOrderId.slice(0, 128) } : {}),
                ...(qrCodeId ? { razorpayQrId: qrCodeId.slice(0, 128) } : {}),
                ...(qrImageUrl ? { razorpayQrImageUrl: qrImageUrl.slice(0, 500) } : {}),
                paymentLinkUrl: resolvedLinkUrl.slice(0, 500),
                qrPayload: resolvedLinkUrl.slice(0, 1000),
                liveApiBacked: true,
                updatedAt: SERVER_TIMESTAMP_SENTINEL,
              }),
            ])
            .catch(() => {});
        }

        return sendJson(res, 200, {
          paymentLinkId: String(link.id || ""),
          paymentLinkUrl: resolvedLinkUrl,
          shortUrl: resolvedLinkUrl,
          checkoutUrl: resolvedLinkUrl,
          referenceId: String(link.reference_id || referenceId),
          paymentLinkStatus: String(link.status || "created"),
          razorpayOrderId: linkOrderId,
          qrCodeId,
          qrImageUrl,
          qrPayload: resolvedLinkUrl,
          expireBy: Number(link.expire_by || expireBy),
          amountPaise: Number(link.amount || finalAmountPaise),
          currency: String(link.currency || "INR"),
          notifySms: Boolean(customerPhone),
          notifyEmail: Boolean(customerEmail),
          keyId: keyId.trim(),
          testMode: true,
        });
      }

      if (req.method === "POST" && url.pathname === "/api/razorpay/orders") {
        if (isLiveKey(keyId)) {
          return sendJson(res, 403, {
            error: "Live Mode Razorpay keys (rzp_live_*) are blocked. SmartBuild permits Test Mode (rzp_test_*) only.",
          });
        }
        let caller = null;
        if (fsClient?.isEnabled) {
          caller = await authenticateCaller(req);
          if (!caller) {
            return sendJson(res, 401, { error: "Valid Firebase Auth ID token required." });
          }
        }
        const { json } = await readJsonBody(req);
        const amountPaise = Number(json.amountPaise || 0);
        const smartBuildOrderId = String(json.orderId || "").trim();
        const receipt = String(json.receipt || smartBuildOrderId || "").slice(0, 40);
        if (!Number.isSafeInteger(amountPaise) || amountPaise < 100) {
          return sendJson(res, 400, { error: "amountPaise must be a safe integer >= 100" });
        }

        let finalAmountPaise = amountPaise;
        let pendingSnap = null;
        if (fsClient?.isEnabled && smartBuildOrderId && /^[a-zA-Z0-9_-]{1,128}$/.test(smartBuildOrderId)) {
          pendingSnap = await fsClient.getDoc(`pending_checkouts/${smartBuildOrderId}`);
          if (pendingSnap?.exists) {
            if (caller && pendingSnap.data.customerUid && pendingSnap.data.customerUid !== caller.uid) {
              return sendJson(res, 403, { error: "Security mismatch: caller UID does not own this checkout session." });
            }
            if (pendingSnap.data.status === "PAID") {
              return sendJson(res, 409, { error: "This order has already been paid." });
            }
            if (pendingSnap.data.checkoutType === "INSTALLMENT") {
              const planId = pendingSnap.data.installmentPlanId || pendingSnap.data.quotationId;
              const instIdx = Number(pendingSnap.data.installmentIndex || 0);
              const planSnap = await fsClient.getDoc(`installment_plans/${planId}`);
              if (!planSnap.exists) {
                return sendJson(res, 404, { error: "Installment plan not found in Firestore." });
              }
              const installments = Array.isArray(planSnap.data.installments) ? planSnap.data.installments : [];
              const targetInst = installments.find((i) => Number(i.index) === instIdx);
              if (!targetInst) {
                return sendJson(res, 404, { error: `Installment #${instIdx} not found.` });
              }
              if (targetInst.status === "PAID") {
                return sendJson(res, 409, { error: `Installment #${instIdx} has already been paid.` });
              }
              if (installments.some((i) => Number(i.index) < instIdx && i.status !== "PAID")) {
                return sendJson(res, 400, { error: "Previous installment must be paid before this installment." });
              }
            } else if (pendingSnap.data.checkoutType === "QUOTATION" && pendingSnap.data.quotationId) {
              const quoteSnap = await fsClient.getDoc(`quotations/${pendingSnap.data.quotationId}`);
              if (!quoteSnap.exists) {
                return sendJson(res, 404, { error: "Quotation not found in Firestore." });
              }
              if (quoteSnap.data.status === "PAID") {
                return sendJson(res, 409, { error: "This quotation has already been paid." });
              }
              if (quoteSnap.data.status !== "ACCEPTED") {
                return sendJson(res, 400, { error: "Only accepted quotations can be paid." });
              }
              const planSnap = await fsClient.getDoc(`installment_plans/${pendingSnap.data.quotationId}`);
              if (planSnap.exists && Number(planSnap.data?.paidAmount || 0) > 0) {
                return sendJson(res, 400, { error: "Installments have already started for this quotation." });
              }
            }
            const authoritativePaise = await resolveAuthoritativeAmountPaise(pendingSnap);
            if (Number.isSafeInteger(authoritativePaise) && authoritativePaise >= 100) {
              finalAmountPaise = authoritativePaise;
            }
          }
        }

        let order = null;
        const existingRzpOrderId = String(pendingSnap?.data?.razorpayOrderId || "").trim();
        if (existingRzpOrderId.startsWith("order_")) {
          try {
            const candidate = await rzpRequest("GET", `/orders/${encodeURIComponent(existingRzpOrderId)}`);
            if (
              candidate &&
              String(candidate.status || "").toLowerCase() !== "paid" &&
              Number(candidate.amount || 0) === finalAmountPaise
            ) {
              order = candidate;
            }
          } catch (_) {}
        }

        if (!order) {
          order = await rzpRequest("POST", "/orders", {
            amount: finalAmountPaise,
            currency: "INR",
            receipt,
            payment_capture: 1,
            notes: json.notes || { platform: "SmartBuild" },
          });
        }
        const checkoutUrl = `${origin}/checkout?razorpayOrderId=${encodeURIComponent(order.id)}&smartBuildOrderId=${encodeURIComponent(
          smartBuildOrderId
        )}&orderNumber=${encodeURIComponent(receipt)}`;

        if (fsClient?.isEnabled && pendingSnap?.exists && pendingSnap.data.status === "PENDING") {
          await fsClient
            .commit([
              fsClient.makePatchWrite(`pending_checkouts/${smartBuildOrderId}`, {
                razorpayOrderId: order.id,
                liveApiBacked: true,
                paymentLinkUrl: checkoutUrl.slice(0, 500),
                updatedAt: SERVER_TIMESTAMP_SENTINEL,
              }),
            ])
            .catch(() => {});
        }

        return sendJson(res, 200, {
          razorpayOrderId: order.id,
          amountPaise: order.amount,
          currency: order.currency,
          status: order.status,
          receipt: order.receipt,
          keyId: keyId.trim(),
          checkoutUrl,
          testMode: true,
        });
      }

      if (req.method === "POST" && url.pathname === "/api/razorpay/verify") {
        let caller = null;
        if (fsClient?.isEnabled) {
          caller = await authenticateCaller(req);
          if (!caller) {
            return sendJson(res, 401, {
              verified: false,
              status: "ERROR",
              message: "Valid Firebase Authentication token required to verify payment.",
            });
          }
        }

        const { json } = await readJsonBody(req);
        const razorpayOrderId = String(json.razorpayOrderId || json.razorpay_order_id || "").trim();
        const razorpayPaymentLinkId = String(
          json.razorpayPaymentLinkId || json.paymentLinkId || json.razorpay_payment_link_id || ""
        ).trim();
        const razorpayPaymentLinkReferenceId = String(
          json.razorpayPaymentLinkReferenceId ||
            json.paymentLinkReferenceId ||
            json.razorpay_payment_link_reference_id ||
            ""
        ).trim();
        const razorpayPaymentLinkStatus = String(
          json.razorpayPaymentLinkStatus || json.paymentLinkStatus || json.razorpay_payment_link_status || ""
        ).trim();
        const razorpayPaymentId = String(json.razorpayPaymentId || json.razorpay_payment_id || "").trim();
        const razorpaySignature = String(json.razorpaySignature || json.razorpay_signature || "").trim();
        const smartBuildOrderId = String(json.smartBuildOrderId || json.orderId || "").trim();
        const expectedAmountPaise = Number(json.expectedAmountPaise || 0);

        const isPaymentLinkVerify = Boolean(razorpayPaymentLinkId && razorpayPaymentLinkReferenceId);
        if (
          !razorpayPaymentId ||
          !razorpaySignature ||
          (!isPaymentLinkVerify && !razorpayOrderId)
        ) {
          return sendJson(res, 400, {
            verified: false,
            status: "FAILED",
            message: "Missing Razorpay payment ID, signature, or order/payment-link reference.",
          });
        }

        const sigOk = isPaymentLinkVerify
          ? verifyPaymentLinkSignature({
              paymentLinkId: razorpayPaymentLinkId,
              paymentLinkReferenceId: razorpayPaymentLinkReferenceId,
              paymentLinkStatus: razorpayPaymentLinkStatus || "paid",
              razorpayPaymentId,
              razorpaySignature,
              keySecret: keySecret.trim(),
            })
          : verifyCheckoutSignature({
              razorpayOrderId,
              razorpayPaymentId,
              razorpaySignature,
              keySecret: keySecret.trim(),
            });
        if (!sigOk) {
          await finalizeFailedAttemptInFirestore({
            smartBuildOrderId,
            callerUid: caller?.uid,
            razorpayOrderId,
            razorpayPaymentLinkId,
            razorpayPaymentId,
            razorpaySignature,
            verificationSource: "HMAC_SHA256_MISMATCH",
            failureReason: "Razorpay HMAC-SHA256 signature verification failed.",
          }).catch(() => {});
          return sendJson(res, 400, {
            verified: false,
            status: "FAILED",
            signatureVerified: false,
            message: "Razorpay HMAC-SHA256 signature verification failed.",
          });
        }

        const payment = await rzpRequest("GET", `/payments/${encodeURIComponent(razorpayPaymentId)}`);
        const payStatus = String(payment.status || "").toLowerCase();
        const payCurrency = String(payment.currency || "INR").toUpperCase();
        const paidPaise = Number(payment.amount || 0);
        const payOrderId = String(payment.order_id || "").trim();
        let effectiveOrderId = payOrderId || razorpayOrderId;

        if (payCurrency !== "INR") {
          return sendJson(res, 400, {
            verified: false,
            status: "FAILED",
            signatureVerified: true,
            message: `Unexpected payment currency '${payCurrency}'. Expected INR.`,
          });
        }

        if (isPaymentLinkVerify) {
          const linkEntity = await rzpRequest("GET", `/payment_links/${encodeURIComponent(razorpayPaymentLinkId)}`);
          const linkOrderId = String(linkEntity.order_id || "").trim();
          const linkPayments = Array.isArray(linkEntity.payments) ? linkEntity.payments : [];
          const hasPaymentEntry = linkPayments.some((p) => String(p.payment_id || "") === razorpayPaymentId);
          if (linkOrderId && payOrderId && linkOrderId !== payOrderId) {
            return sendJson(res, 400, {
              verified: false,
              status: "FAILED",
              signatureVerified: true,
              message: `Payment Link order_id mismatch (${payOrderId} vs ${linkOrderId}).`,
            });
          }
          if (linkPayments.length > 0 && !hasPaymentEntry) {
            return sendJson(res, 400, {
              verified: false,
              status: "FAILED",
              signatureVerified: true,
              message: `Payment ${razorpayPaymentId} is not associated with Payment Link ${razorpayPaymentLinkId}.`,
            });
          }
          effectiveOrderId = payOrderId || linkOrderId || razorpayOrderId;
        } else if (payOrderId !== razorpayOrderId) {
          return sendJson(res, 400, {
            verified: false,
            status: "FAILED",
            signatureVerified: true,
            message: `Payment order_id mismatch (${payOrderId} vs ${razorpayOrderId}).`,
          });
        }
        if (expectedAmountPaise > 0 && paidPaise < expectedAmountPaise) {
          return sendJson(res, 400, {
            verified: false,
            status: "FAILED",
            signatureVerified: true,
            message: `Paid amount (${paidPaise}) is below expected amount (${expectedAmountPaise}).`,
          });
        }

        if (payStatus !== "captured") {
          const uiStatus =
            payStatus === "failed"
              ? "FAILED"
              : payStatus === "authorized"
                ? "AUTHORIZED"
                : "PENDING";
          if (uiStatus === "FAILED") {
            await finalizeFailedAttemptInFirestore({
              smartBuildOrderId,
              callerUid: caller?.uid,
              razorpayOrderId: effectiveOrderId,
              razorpayPaymentLinkId,
              razorpayPaymentId,
              razorpaySignature,
              verificationSource: "RAZORPAY_PAYMENT_FAILED",
              failureReason: payment.error_description || "Payment failed in Razorpay.",
            }).catch(() => {});
          }
          return sendJson(res, 200, {
            verified: false,
            signatureVerified: true,
            status: uiStatus,
            razorpayStatus: payStatus,
            razorpayOrderId: effectiveOrderId,
            razorpayPaymentLinkId,
            razorpayPaymentId,
            amountPaidPaise: paidPaise,
            method: payment.method || "razorpay_test",
            verificationSource: isPaymentLinkVerify ? "RAZORPAY_PAYMENT_LINK_HMAC" : "BACKEND_HMAC_AND_API",
            message:
              uiStatus === "AUTHORIZED"
                ? "Payment is authorized in Razorpay and awaiting capture confirmation."
                : uiStatus === "FAILED"
                  ? payment.error_description || "Razorpay reported payment failure."
                  : `Razorpay payment status is '${payStatus}'.`,
          });
        }

        const sourceLabel = isPaymentLinkVerify ? "RAZORPAY_PAYMENT_LINK_HMAC" : "BACKEND_HMAC_AND_API";
        const fsOutcome = await finalizePaymentInFirestore({
          smartBuildOrderId,
          callerUid: caller?.uid,
          razorpayOrderId: effectiveOrderId,
          razorpayPaymentLinkId,
          razorpayPaymentId,
          razorpaySignature,
          signatureVerified: true,
          amountPaidPaise: paidPaise,
          paymentMethod: payment.method || "razorpay_test",
          verificationSource: sourceLabel,
        });

        return sendJson(res, 200, {
          verified: true,
          signatureVerified: true,
          status: "SUCCESS",
          razorpayStatus: payStatus,
          razorpayOrderId: effectiveOrderId,
          razorpayPaymentLinkId,
          razorpayPaymentId,
          amountPaidPaise: paidPaise,
          method: payment.method || "razorpay_test",
          verificationSource: sourceLabel,
          firestoreAdminConfigured: Boolean(fsClient?.isEnabled),
          firestoreUpdated: Boolean(fsOutcome.firestoreUpdated),
          alreadyRecovered: Boolean(fsOutcome.alreadyRecovered),
          smartBuildOrderId: fsOutcome.smartBuildOrderId || smartBuildOrderId,
          firestoreError: fsOutcome.firestoreError || "",
          message: `Verified Razorpay captured payment ${razorpayPaymentId} (${paidPaise} paise).`,
        });
      }

      if (req.method === "GET" && url.pathname === "/api/razorpay/payment-status") {
        let caller = null;
        if (fsClient?.isEnabled) {
          caller = await authenticateCaller(req);
          if (!caller) {
            return sendJson(res, 401, {
              verified: false,
              status: "ERROR",
              message: "Valid Firebase Authentication token required to reconcile payment status.",
            });
          }
        }

        const rzpOrderId = String(url.searchParams.get("razorpayOrderId") || "").trim();
        const paymentLinkId = String(url.searchParams.get("paymentLinkId") || "").trim();
        const qrCodeId = String(url.searchParams.get("qrCodeId") || "").trim();
        const rzpPaymentId = String(url.searchParams.get("razorpayPaymentId") || "").trim();
        const smartBuildOrderId = String(url.searchParams.get("smartBuildOrderId") || "").trim();
        const expectedAmountPaise = Number(url.searchParams.get("expectedAmountPaise") || 0);

        if (paymentLinkId) {
          const linkEntity = await rzpRequest("GET", `/payment_links/${encodeURIComponent(paymentLinkId)}`);
          const linkStatus = String(linkEntity.status || "").toLowerCase();
          const linkOrderId = String(linkEntity.order_id || rzpOrderId || "").trim();
          const linkPayments = Array.isArray(linkEntity.payments) ? linkEntity.payments : [];

          let orderItems = [];
          if (linkOrderId) {
            try {
              const orderPayResp = await rzpRequest("GET", `/orders/${encodeURIComponent(linkOrderId)}/payments`);
              orderItems = Array.isArray(orderPayResp.items) ? orderPayResp.items : [];
            } catch (_) {}
          }

          let captured = orderItems.find(
            (it) =>
              String(it.status || "").toLowerCase() === "captured" &&
              String(it.currency || "INR").toUpperCase() === "INR" &&
              (expectedAmountPaise <= 0 || Number(it.amount || 0) >= expectedAmountPaise)
          );

          if (!captured && linkPayments.length > 0) {
            const candidateEntry =
              linkPayments.find((p) => String(p.status || "").toLowerCase() === "captured") ||
              linkPayments[linkPayments.length - 1];
            const candId = String(candidateEntry?.payment_id || "").trim();
            if (candId) {
              try {
                const payObj = await rzpRequest("GET", `/payments/${encodeURIComponent(candId)}`);
                if (
                  String(payObj.status || "").toLowerCase() === "captured" &&
                  String(payObj.currency || "INR").toUpperCase() === "INR" &&
                  (expectedAmountPaise <= 0 || Number(payObj.amount || 0) >= expectedAmountPaise)
                ) {
                  captured = payObj;
                }
              } catch (_) {}
            }
          }

          if (captured && (linkStatus === "paid" || expectedAmountPaise <= 0 || Number(captured.amount || 0) >= expectedAmountPaise)) {
            const resolvedRzpOrder = String(captured.order_id || linkOrderId || "");
            const fsOutcome = await finalizePaymentInFirestore({
              smartBuildOrderId,
              callerUid: caller?.uid,
              razorpayOrderId: resolvedRzpOrder,
              razorpayPaymentLinkId: paymentLinkId,
              razorpayPaymentId: captured.id,
              razorpaySignature: "",
              signatureVerified: false,
              amountPaidPaise: Number(captured.amount || linkEntity.amount_paid || 0),
              paymentMethod: captured.method || "razorpay_test",
              verificationSource: "RAZORPAY_PAYMENT_LINK_POLL",
            });
            return sendJson(res, 200, {
              verified: true,
              status: "SUCCESS",
              razorpayStatus: "captured",
              paymentLinkStatus: linkStatus || "paid",
              razorpayPaymentLinkId: paymentLinkId,
              razorpayOrderId: resolvedRzpOrder,
              razorpayPaymentId: captured.id,
              amountPaidPaise: Number(captured.amount || linkEntity.amount_paid || 0),
              method: captured.method || "razorpay_test",
              verificationSource: "RAZORPAY_PAYMENT_LINK_POLL",
              firestoreAdminConfigured: Boolean(fsClient?.isEnabled),
              firestoreUpdated: Boolean(fsOutcome.firestoreUpdated),
              alreadyRecovered: Boolean(fsOutcome.alreadyRecovered),
              smartBuildOrderId: fsOutcome.smartBuildOrderId || smartBuildOrderId,
              firestoreError: fsOutcome.firestoreError || "",
              message: `Captured payment ${captured.id} verified for Payment Link ${paymentLinkId}.`,
            });
          }

          if (linkStatus === "partially_paid") {
            return sendJson(res, 200, {
              verified: false,
              status: "PARTIALLY_PAID",
              razorpayStatus: "partially_paid",
              paymentLinkStatus: "partially_paid",
              razorpayPaymentLinkId: paymentLinkId,
              razorpayOrderId: linkOrderId,
              amountPaidPaise: Number(linkEntity.amount_paid || 0),
              message: "Payment Link is partially paid; full payment required before order confirmation.",
            });
          }

          if (linkStatus === "cancelled" || linkStatus === "expired") {
            return sendJson(res, 200, {
              verified: false,
              status: linkStatus.toUpperCase(),
              razorpayStatus: linkStatus,
              paymentLinkStatus: linkStatus,
              razorpayPaymentLinkId: paymentLinkId,
              razorpayOrderId: linkOrderId,
              message: `Razorpay Payment Link is ${linkStatus}.`,
            });
          }
        }

        if (qrCodeId) {
          try {
            const qrPaymentsResp = await rzpRequest("GET", `/payments/qr_codes/${encodeURIComponent(qrCodeId)}/payments`);
            const qrItems = Array.isArray(qrPaymentsResp.items) ? qrPaymentsResp.items : [];
            const capturedQr = qrItems.find(
              (it) =>
                String(it.status || "").toLowerCase() === "captured" &&
                String(it.currency || "INR").toUpperCase() === "INR" &&
                (expectedAmountPaise <= 0 || Number(it.amount || 0) >= expectedAmountPaise)
            );
            if (capturedQr) {
              const fsOutcome = await finalizePaymentInFirestore({
                smartBuildOrderId,
                callerUid: caller?.uid,
                razorpayOrderId: String(capturedQr.order_id || rzpOrderId || ""),
                razorpayPaymentLinkId: paymentLinkId,
                razorpayPaymentId: capturedQr.id,
                razorpaySignature: "",
                signatureVerified: false,
                amountPaidPaise: Number(capturedQr.amount || 0),
                paymentMethod: capturedQr.method || "upi",
                verificationSource: "RAZORPAY_QR_POLL",
              });
              return sendJson(res, 200, {
                verified: true,
                status: "SUCCESS",
                razorpayStatus: "captured",
                razorpayOrderId: String(capturedQr.order_id || rzpOrderId || ""),
                razorpayPaymentLinkId: paymentLinkId,
                razorpayPaymentId: capturedQr.id,
                amountPaidPaise: Number(capturedQr.amount || 0),
                method: capturedQr.method || "upi",
                verificationSource: "RAZORPAY_QR_POLL",
                firestoreAdminConfigured: Boolean(fsClient?.isEnabled),
                firestoreUpdated: Boolean(fsOutcome.firestoreUpdated),
                alreadyRecovered: Boolean(fsOutcome.alreadyRecovered),
                smartBuildOrderId: fsOutcome.smartBuildOrderId || smartBuildOrderId,
                firestoreError: fsOutcome.firestoreError || "",
                message: `Captured QR payment ${capturedQr.id} verified.`,
              });
            }
          } catch (_) {
            // Fall through to order / payment polling
          }
        }

        if (rzpOrderId) {
          const paymentsResp = await rzpRequest("GET", `/orders/${encodeURIComponent(rzpOrderId)}/payments`);
          const items = Array.isArray(paymentsResp.items) ? paymentsResp.items : [];
          const captured = items.find(
            (it) =>
              String(it.status || "").toLowerCase() === "captured" &&
              (expectedAmountPaise <= 0 || Number(it.amount || 0) >= expectedAmountPaise)
          );
          if (captured) {
            const fsOutcome = await finalizePaymentInFirestore({
              smartBuildOrderId,
              callerUid: caller?.uid,
              razorpayOrderId: rzpOrderId,
              razorpayPaymentLinkId: paymentLinkId,
              razorpayPaymentId: captured.id,
              razorpaySignature: "",
              signatureVerified: false,
              amountPaidPaise: Number(captured.amount || 0),
              paymentMethod: captured.method || "razorpay_test",
              verificationSource: "BACKEND_ORDER_POLL",
            });
            return sendJson(res, 200, {
              verified: true,
              status: "SUCCESS",
              razorpayStatus: "captured",
              razorpayOrderId: rzpOrderId,
              razorpayPaymentLinkId: paymentLinkId,
              razorpayPaymentId: captured.id,
              amountPaidPaise: Number(captured.amount || 0),
              method: captured.method || "razorpay_test",
              verificationSource: "BACKEND_ORDER_POLL",
              firestoreAdminConfigured: Boolean(fsClient?.isEnabled),
              firestoreUpdated: Boolean(fsOutcome.firestoreUpdated),
              alreadyRecovered: Boolean(fsOutcome.alreadyRecovered),
              smartBuildOrderId: fsOutcome.smartBuildOrderId || smartBuildOrderId,
              firestoreError: fsOutcome.firestoreError || "",
              message: `Captured payment ${captured.id} verified for order ${rzpOrderId}.`,
            });
          }

          const authorized = items.find((it) => String(it.status || "").toLowerCase() === "authorized");
          if (authorized) {
            return sendJson(res, 200, {
              verified: false,
              status: "AUTHORIZED",
              razorpayStatus: "authorized",
              razorpayOrderId: rzpOrderId,
              razorpayPaymentLinkId: paymentLinkId,
              razorpayPaymentId: authorized.id || "",
              message: "Payment is authorized and awaiting capture in Razorpay.",
            });
          }

          const failed = items.find((it) => String(it.status || "").toLowerCase() === "failed");
          if (failed) {
            return sendJson(res, 200, {
              verified: false,
              status: "FAILED",
              razorpayStatus: "failed",
              razorpayOrderId: rzpOrderId,
              razorpayPaymentLinkId: paymentLinkId,
              razorpayPaymentId: failed.id || "",
              message: failed.error_description || "Razorpay payment failed.",
            });
          }
        } else if (rzpPaymentId) {
          const payment = await rzpRequest("GET", `/payments/${encodeURIComponent(rzpPaymentId)}`);
          const payStatus = String(payment.status || "").toLowerCase();
          const paidPaise = Number(payment.amount || 0);
          if (payStatus === "captured" && (expectedAmountPaise <= 0 || paidPaise >= expectedAmountPaise)) {
            const fsOutcome = await finalizePaymentInFirestore({
              smartBuildOrderId,
              callerUid: caller?.uid,
              razorpayOrderId: payment.order_id || rzpOrderId,
              razorpayPaymentLinkId: paymentLinkId,
              razorpayPaymentId: payment.id || rzpPaymentId,
              razorpaySignature: "",
              signatureVerified: false,
              amountPaidPaise: paidPaise,
              paymentMethod: payment.method || "razorpay_test",
              verificationSource: "BACKEND_PAYMENT_POLL",
            });
            return sendJson(res, 200, {
              verified: true,
              status: "SUCCESS",
              razorpayStatus: "captured",
              razorpayOrderId: payment.order_id || "",
              razorpayPaymentLinkId: paymentLinkId,
              razorpayPaymentId: payment.id || rzpPaymentId,
              amountPaidPaise: paidPaise,
              method: payment.method || "razorpay_test",
              verificationSource: "BACKEND_PAYMENT_POLL",
              firestoreAdminConfigured: Boolean(fsClient?.isEnabled),
              firestoreUpdated: Boolean(fsOutcome.firestoreUpdated),
              alreadyRecovered: Boolean(fsOutcome.alreadyRecovered),
              smartBuildOrderId: fsOutcome.smartBuildOrderId || smartBuildOrderId,
              firestoreError: fsOutcome.firestoreError || "",
            });
          }
        }

        const cachedWebhook =
          (rzpPaymentId && webhookEventsByPaymentId.get(rzpPaymentId)) ||
          (paymentLinkId && webhookEventsByPaymentLinkId.get(paymentLinkId)) ||
          (rzpOrderId && webhookEventsByOrderId.get(rzpOrderId));
        if (cachedWebhook) {
          if (cachedWebhook.verified && fsClient?.isEnabled) {
            const fsOutcome = await finalizePaymentInFirestore({
              smartBuildOrderId,
              callerUid: caller?.uid,
              razorpayOrderId: cachedWebhook.razorpayOrderId || rzpOrderId,
              razorpayPaymentLinkId: cachedWebhook.razorpayPaymentLinkId || paymentLinkId,
              razorpayPaymentId: cachedWebhook.razorpayPaymentId || rzpPaymentId,
              razorpaySignature: "",
              signatureVerified: false,
              amountPaidPaise: cachedWebhook.amountPaidPaise,
              paymentMethod: cachedWebhook.method || "webhook",
              verificationSource: cachedWebhook.verificationSource || "RAZORPAY_WEBHOOK",
            });
            return sendJson(res, 200, {
              ...cachedWebhook,
              firestoreAdminConfigured: Boolean(fsClient?.isEnabled),
              firestoreUpdated: Boolean(fsOutcome.firestoreUpdated),
              smartBuildOrderId: fsOutcome.smartBuildOrderId || smartBuildOrderId,
              firestoreError: fsOutcome.firestoreError || "",
            });
          }
          return sendJson(res, 200, {
            ...cachedWebhook,
            firestoreAdminConfigured: Boolean(fsClient?.isEnabled),
          });
        }

        return sendJson(res, 200, {
          verified: false,
          status: "PENDING",
          razorpayOrderId: rzpOrderId,
          razorpayPaymentLinkId: paymentLinkId,
          razorpayPaymentId: rzpPaymentId,
          firestoreAdminConfigured: Boolean(fsClient?.isEnabled),
          message: "Payment is still pending confirmation in Razorpay.",
        });
      }

      if (req.method === "POST" && url.pathname === "/api/razorpay/webhook") {
        const { raw, json } = await readJsonBody(req);
        const sigHeader = String(req.headers["x-razorpay-signature"] || "");
        if (!verifyWebhookSignature(raw, sigHeader, webhookSecret.trim())) {
          return sendJson(res, 401, { ok: false, error: "Invalid webhook signature" });
        }
        const event = String(json.event || "");
        const eventIdHeader = String(req.headers["x-razorpay-event-id"] || "").trim();
        const payEntity = json?.payload?.payment?.entity || {};
        const paymentLinkEntity = json?.payload?.payment_link?.entity || {};
        const orderEntity = json?.payload?.order?.entity || {};
        const plinkId = String(paymentLinkEntity.id || payEntity.notes?.payment_link_id || "").trim();
        const orderId = String(payEntity.order_id || orderEntity.id || paymentLinkEntity.order_id || "").trim();
        const paymentId = String(payEntity.id || "").trim();
        const sbOrderIdHint = String(
          paymentLinkEntity.notes?.smartbuild_order_id ||
            orderEntity.notes?.smartbuild_order_id ||
            payEntity.notes?.smartbuild_order_id ||
            ""
        ).trim();
        const dedupKey =
          eventIdHeader ||
          (event && (paymentId || orderId || plinkId) ? `${event}:${plinkId}:${orderId}:${paymentId}` : "");

        if (dedupKey && processedWebhookKeys.has(dedupKey)) {
          const cached =
            (paymentId && webhookEventsByPaymentId.get(paymentId)) ||
            (plinkId && webhookEventsByPaymentLinkId.get(plinkId)) ||
            (orderId && webhookEventsByOrderId.get(orderId)) ||
            null;
          return sendJson(res, 200, {
            ok: true,
            duplicate: true,
            firestoreUpdated: false,
            recorded: cached,
          });
        }

        const isPaymentLinkPartial = event === "payment_link.partially_paid";
        const linkExpectedPaise = Number(paymentLinkEntity.amount || 0);
        const linkPaidPaise = Number(paymentLinkEntity.amount_paid || 0);
        const isPaymentLinkFullPaid =
          event === "payment_link.paid" &&
          (linkExpectedPaise <= 0 || linkPaidPaise >= linkExpectedPaise || Number(payEntity.amount || 0) >= linkExpectedPaise);
        const isCapturedEvent = event === "payment.captured" || event === "order.paid" || isPaymentLinkFullPaid;
        const isFailedEvent = event === "payment.failed";
        const isCancelledOrExpiredEvent = event === "payment_link.cancelled" || event === "payment_link.expired";
        const isAuthorizedEvent = event === "payment.authorized";
        const amountPaidPaise = Number(payEntity.amount || paymentLinkEntity.amount_paid || paymentLinkEntity.amount || 0);
        const verificationSource = event.startsWith("payment_link")
          ? "RAZORPAY_PAYMENT_LINK_WEBHOOK"
          : "RAZORPAY_WEBHOOK";

        const record = {
          verified: isCapturedEvent,
          status: isFailedEvent
            ? "FAILED"
            : isPaymentLinkPartial
              ? "PARTIALLY_PAID"
              : event === "payment_link.cancelled"
                ? "CANCELLED"
                : event === "payment_link.expired"
                  ? "EXPIRED"
                  : isCapturedEvent
                    ? "SUCCESS"
                    : isAuthorizedEvent
                      ? "AUTHORIZED"
                      : "PENDING",
          event,
          razorpayOrderId: orderId,
          razorpayPaymentLinkId: plinkId,
          razorpayPaymentId: paymentId,
          amountPaidPaise,
          method: payEntity.method || "webhook",
          verificationSource,
          receivedAt: new Date().toISOString(),
        };
        if (orderId) webhookEventsByOrderId.set(orderId, record);
        if (paymentId) webhookEventsByPaymentId.set(paymentId, record);
        if (plinkId) webhookEventsByPaymentLinkId.set(plinkId, record);

        let firestoreUpdated = false;
        if (isCapturedEvent && (orderId || plinkId || sbOrderIdHint) && fsClient?.isEnabled) {
          const fsOutcome = await finalizePaymentInFirestore({
            smartBuildOrderId: sbOrderIdHint,
            callerUid: null,
            razorpayOrderId: orderId,
            razorpayPaymentLinkId: plinkId,
            razorpayPaymentId: paymentId,
            razorpaySignature: "",
            signatureVerified: false,
            amountPaidPaise,
            paymentMethod: payEntity.method || "webhook",
            verificationSource,
          }).catch(() => ({ firestoreUpdated: false }));
          firestoreUpdated = Boolean(fsOutcome?.firestoreUpdated);
        } else if ((isFailedEvent || isCancelledOrExpiredEvent) && (orderId || plinkId || sbOrderIdHint) && fsClient?.isEnabled) {
          const failOutcome = await finalizeFailedAttemptInFirestore({
            smartBuildOrderId: sbOrderIdHint,
            callerUid: null,
            razorpayOrderId: orderId,
            razorpayPaymentLinkId: plinkId,
            razorpayPaymentId: paymentId,
            razorpaySignature: "",
            verificationSource: `${verificationSource}_FAILED`,
            failureReason: payEntity.error_description || `Payment ${record.status.toLowerCase()} in Razorpay webhook.`,
          }).catch(() => ({ firestoreUpdated: false }));
          firestoreUpdated = Boolean(failOutcome?.firestoreUpdated);
        }

        if (dedupKey) {
          if (processedWebhookKeys.size >= 5000) {
            processedWebhookKeys.clear();
          }
          processedWebhookKeys.add(dedupKey);
        }

        return sendJson(res, 200, { ok: true, duplicate: false, firestoreUpdated, recorded: record });
      }

      return sendJson(res, 404, { error: "Not found" });
    } catch (err) {
      return sendJson(res, err.statusCode || 500, {
        verified: false,
        status: "ERROR",
        error: err.message || "Internal server error",
      });
    }
  });
}

if (require.main === module) {
  const srv = createServer();
  srv.listen(PORT, HOST, () => {
    console.log(`SmartBuild Razorpay free-tier verifier listening on http://${HOST}:${PORT}`);
  });
}

module.exports = {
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
  buildSmartBuildCallbackUrl,
  SERVER_TIMESTAMP_SENTINEL,
};
