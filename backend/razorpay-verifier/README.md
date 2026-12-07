# SmartBuild Razorpay Test Mode Verifier (Free-Tier Compatible)

This lightweight, zero-dependency Node.js microservice creates Razorpay Test Mode orders, serves the external browser hosted checkout page, verifies HMAC-SHA256 signatures, fetches live payment status from Razorpay Test Mode APIs, and atomically commits verified payment/order state into Firestore **without requiring Firebase Blaze or Cloud Functions**.

> **Credential Protection**: Keep `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET`, and `FIREBASE_SERVICE_ACCOUNT_JSON` **only** on this Node.js backend. Never embed `RAZORPAY_KEY_SECRET` in Android `.env`, `BuildConfig`, APK resources, or client-side code.

## Endpoints
- `GET /health` — Health & Test Mode readiness check (`status: "RUNNING"`, `razorpayTestMode: true`, `port: 8787`, `host: "0.0.0.0"`, Firestore Admin status)
- `POST /api/razorpay/orders` — Creates a Razorpay Test Mode Order (`rzp_test_*` only, `payment_capture: 1`) and returns `checkoutUrl`
- `GET /checkout` — Serves the SmartBuild Razorpay Standard Checkout HTML page for external browser launch (fetches the authoritative order from `GET /v1/orders/{razorpayOrderId}` and locks the amount)
- `POST|GET /checkout/callback` — Receives Razorpay redirect POST/GET callbacks and forwards them via `smartbuild://payment-callback?...` back into the active Android screen
- `POST /api/razorpay/verify` — Verifies Firebase ID token (`Authorization: Bearer <token>`), checks HMAC-SHA256 `razorpay_order_id|razorpay_payment_id` signature, fetches `GET /v1/payments/{id}`, confirms `status === "captured"`, matching `order_id` and amount, and atomically commits `payments`, `material_orders`/`installment_plans`/`quotations`, `materials` stock decrements, `settlements`, `pending_checkouts`, and `notifications` in Firestore
- `GET /api/razorpay/payment-status` — Reconciles status from `GET /v1/orders/{id}/payments` and recorded webhook events (auto-recovers Firestore state if the customer closed the app after paying)
- `POST /api/razorpay/webhook` — Verifies `x-razorpay-signature` and processes `payment.captured`, `order.paid`, `payment.authorized`, and `payment.failed`

## Running on Windows (Port `8787`, Host `0.0.0.0`)

### Option A: PowerShell
```powershell
$env:HOST="0.0.0.0"
$env:PORT="8787"
$env:RAZORPAY_KEY_ID="rzp_test_your_key_id"
$env:RAZORPAY_KEY_SECRET="your_razorpay_test_secret"
$env:RAZORPAY_WEBHOOK_SECRET="your_webhook_secret"
$env:FIREBASE_SERVICE_ACCOUNT_JSON="C:\path\to\firebase-service-account.json"
node backend/razorpay-verifier/server.js
```

### Option B: Command Prompt (`cmd`)
```cmd
set HOST=0.0.0.0
set PORT=8787
set RAZORPAY_KEY_ID=rzp_test_your_key_id
set RAZORPAY_KEY_SECRET=your_razorpay_test_secret
set RAZORPAY_WEBHOOK_SECRET=your_webhook_secret
set FIREBASE_SERVICE_ACCOUNT_JSON=C:\path\to\firebase-service-account.json
node backend/razorpay-verifier/server.js
```

## Windows Firewall & Wi-Fi Physical Phone Testing
1. Find your PC's Wi-Fi IPv4 address using `ipconfig` (under `Wireless LAN adapter Wi-Fi`, e.g. `<PC_WIFI_IPV4>`).
2. Allow TCP port `8787` on your Private Wi-Fi profile in an Administrator PowerShell:
   ```powershell
   New-NetFirewallRule -DisplayName "SmartBuild Razorpay Verifier 8787" -Direction Inbound -Protocol TCP -LocalPort 8787 -Action Allow -Profile Private
   ```
3. Verify from your phone's browser by opening `http://<PC_WIFI_IPV4>:8787/health`.
4. Backend target profiles in SmartBuild Android:
   - **Android Emulator**: `http://10.0.2.2:8787`
   - **Physical Android Phone (Same Wi-Fi)**: `http://<PC_WIFI_IP>:8787` (configurable in `RazorpayBackendConfig.kt`, `.env`, or the in-app Debug Server Connection panel)
   - **Hosted Backend**: `https://your-verifier-host.example.com`

## Deploying as a Public HTTPS Service on Google Cloud Run (`gen-lang-client-0804225082`)

Because AI Studio preview URLs (`https://ais-dev-*.run.app`) redirect unauthenticated HTTP requests to `/__cookie_check.html`, deploy `backend/razorpay-verifier/` as a standalone public Cloud Run service using Cloud Run Application Default Credentials (`roles/datastore.user`) and Google Cloud Secret Manager:

```bash
gcloud config set project gen-lang-client-0804225082

gcloud services enable \
  run.googleapis.com \
  cloudbuild.googleapis.com \
  artifactregistry.googleapis.com \
  secretmanager.googleapis.com

gcloud run deploy smartbuild-razorpay-verifier \
  --source backend/razorpay-verifier \
  --region asia-southeast1 \
  --allow-unauthenticated \
  --min-instances=0 \
  --max-instances=2 \
  --cpu=1 \
  --memory=256Mi \
  --set-env-vars "NODE_ENV=production,MOCK_PAYMENTS_ENABLED=true,FIREBASE_PROJECT_ID=gen-lang-client-0804225082,FIRESTORE_DATABASE_ID=ai-studio-android-smartbui-fa34dd04-196a-4ee1-b3a6-218cf073a6e5" \
  --set-secrets "RAZORPAY_KEY_ID=RAZORPAY_KEY_ID:latest,RAZORPAY_KEY_SECRET=RAZORPAY_KEY_SECRET:latest,RAZORPAY_WEBHOOK_SECRET=RAZORPAY_WEBHOOK_SECRET:latest"
```

Verify publicly before updating `RAZORPAY_BACKEND_URL` in AI Studio Secrets and `RazorpayBackendConfig.AUTHORITATIVE_PUBLIC_BACKEND_URL`:
```bash
curl -i https://<your-cloud-run-url>/health
```
It must return `HTTP/2 200`, `Content-Type: application/json`, and `{"ok":true,"status":"RUNNING","razorpayTestMode":true,"firestoreAdminConfigured":true,"firestoreAuthMode":"adc",...}`.

## Test Payment Credentials
- **UPI Success**: `success@razorpay`
- **UPI Failure**: `failure@razorpay`

## Running Backend Tests
```bash
node --test backend/razorpay-verifier/server.test.js
```

