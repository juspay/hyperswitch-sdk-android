// Demo server for the Card Form SDK demo app. Sandbox only.
//
// It answers the route from the guide with the reply from the guide:
//   POST /api/payment-method-session  ->  { vault_details }
//
// vault_details comes from POST /payments with the header X-Integration-Type: server. The payment
// is created without confirming it, so no money moves.
const express = require("express");

const API_BASE_URL = process.env.HYPERSWITCH_BASE_URL?.replace(/\/$/, ""); // https://app.hyperswitch.io/api
const API_KEY = process.env.HYPERSWITCH_API_KEY; // secret: never send it to the app
const PROFILE_ID = process.env.HYPERSWITCH_PROFILE_ID;
const PORT = process.env.DEMO_SERVER_PORT || 5390;
const CUSTOMER_ID = process.env.DEMO_CUSTOMER_ID || "card_form_demo";

for (const [name, value] of Object.entries({
  HYPERSWITCH_BASE_URL: API_BASE_URL,
  HYPERSWITCH_API_KEY: API_KEY,
  HYPERSWITCH_PROFILE_ID: PROFILE_ID,
})) {
  if (!value) {
    console.error(`${name} is not set. See .env.example.`);
    process.exit(1);
  }
}

class ApiError extends Error {}

// --- The calls to Hyperswitch, kept for the demo app's "What happened" view ---

// Only these values are shown. Every other text or number is masked; field names always stay.
const VISIBLE = new Set([
  "X-Integration-Type", "Content-Type", "status", "amount", "currency", "confirm", "setup_future_usage", "vault_type",
  "name", "email", "payment_method", "payment_method_type",
  "payment_method_subtype", "card_network", "last4_digits", "expiry_month", "expiry_year", "code", "message", "type",
]);

function mask(value, key) {
  if (value === null || typeof value === "boolean") return value;
  if (Array.isArray(value)) return value.map((item) => mask(item, key));
  if (typeof value === "object") {
    return Object.fromEntries(Object.entries(value).map(([name, item]) => [name, mask(item, name)]));
  }
  return VISIBLE.has(key) ? value : "••••";
}

let latestCalls = []; // the calls made for the latest request from the app
let customerCall; // made once, shown with every request

// `show` picks the part of the reply that matters here; error messages carry no request or reply.
async function callApi({ step, method, path, headers, body, show = (reply) => reply, noteFor = () => null }) {
  const startedAt = Date.now();
  const response = await fetch(`${API_BASE_URL}${path}`, {
    method,
    headers: { "Content-Type": "application/json", ...headers },
    body: body && JSON.stringify(body),
  });
  const reply = await response.json().catch(() => ({}));
  const code = reply.error?.code;
  const shownPath = path.replace(/(payment-method-sessions\/)[^/]+/, "$1{session_id}");
  const call = {
    step,
    method,
    url: `${API_BASE_URL}${shownPath}`,
    headers: mask(headers),
    request: body ? mask(body) : null,
    status: response.status,
    duration_ms: Date.now() - startedAt,
    note: noteFor(code),
    response: mask(response.ok ? show(reply) : { error: { code, message: reply.error?.message } }),
  };
  latestCalls.push(call);
  if (!response.ok) {
    const error = new ApiError(`${method} ${shownPath} failed: ${response.status} ${code ?? ""}`.trim());
    error.code = code;
    error.call = call;
    throw error;
  }
  return { reply, call };
}

// --- Hyperswitch ---

// The customer must exist before a payment can use it.
async function ensureCustomer() {
  if (customerCall) {
    latestCalls.push(customerCall);
    return;
  }
  try {
    const { call } = await callApi({
      step: "Create the customer (once)",
      method: "POST",
      path: "/v1/customers",
      headers: { Authorization: `api-key=${API_KEY}`, "X-Profile-Id": PROFILE_ID },
      body: { merchant_reference_id: CUSTOMER_ID, name: "Card Form Demo", email: "demo@example.com" },
      show: ({ id, merchant_reference_id, name, email }) => ({ id, merchant_reference_id, name, email }),
      noteFor: (code) => (code === "IR_12" ? "This customer already exists from an earlier run, so it is reused." : null),
    });
    customerCall = call;
  } catch (error) {
    if (error.code !== "IR_12") throw error;
    customerCall = error.call;
  }
}

async function createVaultDetails() {
  latestCalls = [];
  await ensureCustomer();
  const { reply: payment } = await callApi({
    step: "Create the payment, without confirming it",
    method: "POST",
    path: "/payments",
    headers: { "api-key": API_KEY, "X-Integration-Type": "server" },
    body: {
      amount: 100,
      currency: "USD",
      confirm: false,
      profile_id: PROFILE_ID,
      customer_id: CUSTOMER_ID,
      setup_future_usage: "on_session", // keeps the card for this customer
    },
    show: ({ payment_id, status, amount, currency, customer_id, session_tokens }) => ({
      payment_id, status, amount, currency, customer_id,
      session_tokens: { vault_details: session_tokens?.vault_details ?? null },
    }),
    noteFor: (code) => (code ? null : "Shortened: the full reply also has the payment method list and the wallet tokens."),
  });
  const vaultDetails = payment.session_tokens?.vault_details;
  if (!vaultDetails) {
    throw new ApiError("The payment has no vault_details. Ask the Hyperswitch team to enable the vault and server-side integration for this profile.");
  }
  return vaultDetails;
}

// The session the credential belongs to. The API does not return its id on its own.
function sessionIdOf(sdkAuthorization) {
  const claims = Buffer.from(sdkAuthorization, "base64").toString("utf8").split(",");
  const claim = claims.find((entry) => entry.startsWith("payment_method_session_id="));
  if (!claim) throw new ApiError("The credential names no payment method session.");
  return claim.slice("payment_method_session_id=".length);
}

// --- Routes for the app ---

const app = express();

app.get("/health", (_req, res) => res.json({ server: "card-form-demo" }));

app.post("/api/payment-method-session", async (_req, res) => {
  res.json({ vault_details: await createVaultDetails() });
});

// A session and the customer's saved cards, for the CVC form (section 2.5 of the guide).
app.post("/api/saved-cards", async (_req, res) => {
  const vaultDetails = await createVaultDetails();
  if (vaultDetails.vault_type !== "hyperswitch") {
    throw new ApiError("Saved cards are listed for the Hyperswitch vault only.");
  }
  const sdkAuthorization = vaultDetails.vault_data.sdk_authorization;
  const { reply: list } = await callApi({
    step: "List the customer's saved cards",
    method: "GET",
    path: `/v1/payment-method-sessions/${sessionIdOf(sdkAuthorization)}/list-payment-methods`,
    headers: { Authorization: sdkAuthorization },
    show: ({ customer_payment_methods }) => ({
      customer_payment_methods: (customer_payment_methods ?? []).map(
        ({ payment_method_token, requires_cvv, payment_method_data }) => ({
          payment_method_token,
          requires_cvv,
          payment_method_data: {
            card: {
              card_network: payment_method_data?.card?.card_network ?? null,
              last4_digits: payment_method_data?.card?.last4_digits ?? null,
              expiry_month: payment_method_data?.card?.expiry_month ?? null,
              expiry_year: payment_method_data?.card?.expiry_year ?? null,
            },
          },
        }),
      ),
    }),
    noteFor: (code) => (code ? null : "Shortened to the fields the app uses."),
  });
  res.json({ vault_details: vaultDetails, customer_payment_methods: list.customer_payment_methods ?? [] });
});

// The calls this server made to Hyperswitch for the latest request, with secrets masked.
app.get("/api/calls", (_req, res) => res.json({ calls: latestCalls }));

app.use((error, _req, res, _next) => {
  const message = error instanceof ApiError ? error.message : "Could not reach Hyperswitch";
  console.error(message);
  res.status(502).json({ error: message });
});

app.listen(PORT, "127.0.0.1", () => console.log(`Card Form demo server on http://localhost:${PORT}`));
