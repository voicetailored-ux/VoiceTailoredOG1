// Minimal example backend — run this yourself, never embed the key in the app.
// npm install (reads package.json — see that file for the exact deps)
// Needs Node 18+ for the built-in global fetch() used below.
// ANTHROPIC_API_KEY=sk-... TWILIO_ACCOUNT_SID=... TWILIO_AUTH_TOKEN=... TWILIO_FROM_NUMBER=+1... node server.js

const crypto = require("crypto");
const express = require("express");
const bcrypt = require("bcryptjs");
const app = express();
app.use(express.json());

// ---------------------------------------------------------------------------
// Account storage — IN-MEMORY, FOR THIS EXAMPLE ONLY.
//
// This resets every time the process restarts and doesn't work across more
// than one server instance. Before shipping, replace `users` and `sessions`
// with a real database (accounts table + sessions table, or a JWT scheme
// instead of opaque session tokens if you'd rather not store sessions at
// all). Also genuinely missing here, listed honestly rather than silently
// skipped:
//  - Rate limiting on /auth/signup and /auth/resend — as written, someone
//    could hit either endpoint repeatedly to spam a phone number with texts
//    (an SMS-pumping cost/abuse vector), or brute-force /auth/verify's
//    6-digit code given enough attempts. There's a small per-account
//    attempt cap on /auth/verify below, but nothing stops someone from
//    hitting /auth/signup or /auth/resend at high volume across many
//    numbers. Add IP- and phone-based rate limiting before this is public.
//  - Session tokens never expire or get revoked server-side. Sign-out
//    (AccountManager.clearSession in the app) only forgets the token on
//    that device — the token itself is still "valid" here forever. Add
//    expiry and a real revocation list/table.
//  - No link between an account here and a Play Store subscription —
//    SubscriptionManager/BillingManager are independent of this file
//    entirely right now. Tying them together (so a subscription follows
//    the account across devices/reinstalls, not just the Play account) is
//    a real next step, not implemented here.
const users = new Map(); // phone -> { passwordHash, verified, pendingCode, pendingCodeExpiresAt, verifyAttempts }
const sessions = new Map(); // token -> phone

const PHONE_REGEX = /^\+[1-9]\d{7,14}$/; // E.164 — must match PhoneValidation.kt on the app side
const CODE_TTL_MS = 10 * 60 * 1000; // 10 minutes
const MAX_VERIFY_ATTEMPTS = 5;

function generateCode() {
  return String(crypto.randomInt(100000, 1000000)); // 6 digits, zero-padding not needed at this range
}

function generateSessionToken() {
  return crypto.randomBytes(32).toString("hex");
}

/**
 * Sends an SMS via Twilio's REST API directly (no twilio npm package, to
 * keep this example's dependency list small — just an HTTP POST with
 * Basic Auth). Falls back to logging instead of sending when Twilio env
 * vars aren't set, so local development doesn't require a real Twilio
 * account just to exercise the rest of the flow.
 */
async function sendSms(to, body) {
  const { TWILIO_ACCOUNT_SID, TWILIO_AUTH_TOKEN, TWILIO_FROM_NUMBER } = process.env;
  if (!TWILIO_ACCOUNT_SID || !TWILIO_AUTH_TOKEN || !TWILIO_FROM_NUMBER) {
    console.warn(`[dev, no Twilio configured] Would text ${to}: "${body}"`);
    return;
  }
  const auth = Buffer.from(`${TWILIO_ACCOUNT_SID}:${TWILIO_AUTH_TOKEN}`).toString("base64");
  const params = new URLSearchParams({ To: to, From: TWILIO_FROM_NUMBER, Body: body });
  const response = await fetch(
    `https://api.twilio.com/2010-04-01/Accounts/${TWILIO_ACCOUNT_SID}/Messages.json`,
    {
      method: "POST",
      headers: {
        Authorization: `Basic ${auth}`,
        "content-type": "application/x-www-form-urlencoded",
      },
      body: params,
    }
  );
  if (!response.ok) {
    const errorText = await response.text();
    throw new Error(`Twilio send failed (${response.status}): ${errorText}`);
  }
}

app.post("/auth/signup", async (req, res) => {
  try {
    const phone = String(req.body.phone || "").trim();
    const password = String(req.body.password || "");

    if (!PHONE_REGEX.test(phone)) {
      return res.status(400).json({ ok: false, error: "That doesn't look like a valid phone number." });
    }
    if (password.length < 8) {
      return res.status(400).json({ ok: false, error: "Password must be at least 8 characters." });
    }

    const existing = users.get(phone);
    if (existing && existing.verified) {
      return res.status(409).json({ ok: false, error: "An account with this phone number already exists." });
    }

    const passwordHash = await bcrypt.hash(password, 10);
    const code = generateCode();
    users.set(phone, {
      passwordHash,
      verified: false,
      pendingCode: code,
      pendingCodeExpiresAt: Date.now() + CODE_TTL_MS,
      verifyAttempts: 0,
    });

    await sendSms(phone, `Your Tailor verification code is ${code}. It expires in 10 minutes.`);
    res.json({ ok: true });
  } catch (err) {
    console.error(err);
    res.status(500).json({ ok: false, error: "Something went wrong creating your account. Please try again." });
  }
});

app.post("/auth/verify", (req, res) => {
  const phone = String(req.body.phone || "").trim();
  const code = String(req.body.code || "").trim();

  const user = users.get(phone);
  if (!user) {
    return res.status(404).json({ ok: false, error: "No pending sign-up found for that phone number." });
  }
  if (user.verified) {
    return res.status(409).json({ ok: false, error: "This account is already verified — try signing in instead." });
  }
  if (user.verifyAttempts >= MAX_VERIFY_ATTEMPTS) {
    return res.status(429).json({ ok: false, error: "Too many attempts. Request a new code and try again." });
  }
  if (!user.pendingCode || Date.now() > user.pendingCodeExpiresAt) {
    return res.status(400).json({ ok: false, error: "That code has expired. Request a new one." });
  }

  user.verifyAttempts += 1;
  if (code !== user.pendingCode) {
    return res.status(400).json({ ok: false, error: "That code doesn't match. Please check and try again." });
  }

  user.verified = true;
  user.pendingCode = null;
  user.pendingCodeExpiresAt = null;
  user.verifyAttempts = 0;

  const token = generateSessionToken();
  sessions.set(token, phone);
  res.json({ ok: true, token });
});

app.post("/auth/resend", async (req, res) => {
  try {
    const phone = String(req.body.phone || "").trim();
    const user = users.get(phone);
    if (!user) {
      return res.status(404).json({ ok: false, error: "No pending sign-up found for that phone number." });
    }
    if (user.verified) {
      return res.status(409).json({ ok: false, error: "This account is already verified." });
    }

    user.pendingCode = generateCode();
    user.pendingCodeExpiresAt = Date.now() + CODE_TTL_MS;
    user.verifyAttempts = 0;

    await sendSms(phone, `Your Tailor verification code is ${user.pendingCode}. It expires in 10 minutes.`);
    res.json({ ok: true });
  } catch (err) {
    console.error(err);
    res.status(500).json({ ok: false, error: "Something went wrong sending a new code. Please try again." });
  }
});

app.post("/auth/login", async (req, res) => {
  try {
    const phone = String(req.body.phone || "").trim();
    const password = String(req.body.password || "");

    const user = users.get(phone);
    if (!user) {
      return res.status(404).json({ ok: false, error: "No account found with that phone number." });
    }
    if (!user.verified) {
      return res.status(403).json({ ok: false, error: "This account hasn't been verified yet — check for a text with your code." });
    }

    const passwordMatches = await bcrypt.compare(password, user.passwordHash);
    if (!passwordMatches) {
      return res.status(401).json({ ok: false, error: "Incorrect phone number or password." });
    }

    const token = generateSessionToken();
    sessions.set(token, phone);
    res.json({ ok: true, token });
  } catch (err) {
    console.error(err);
    res.status(500).json({ ok: false, error: "Something went wrong signing you in. Please try again." });
  }
});

app.post("/plan", async (req, res) => {
  try {
    const response = await fetch("https://api.anthropic.com/v1/messages", {
      method: "POST",
      headers: {
        "content-type": "application/json",
        "x-api-key": process.env.ANTHROPIC_API_KEY,
        "anthropic-version": "2023-06-01",
      },
      body: JSON.stringify({
        model: "claude-sonnet-4-6",
        // Higher than a plain text reply needs, since a turn that uses
        // web search spends tokens on the search step itself before
        // producing the final JSON answer.
        max_tokens: 1024,
        messages: [{ role: "user", content: req.body.prompt }],
        // Live internet access for anything time-sensitive (news, weather,
        // scores, prices, "who is the current..."). This is a server-side
        // tool: Anthropic runs the search and returns the results as part
        // of the same response — no second request needed from us.
        tools: [{ type: "web_search_20250305", name: "web_search" }],
      }),
    });
    const data = await response.json();

    // When web search is used, data.content contains a mix of block types
    // (server_tool_use, web_search_tool_result, text) — the JSON answer we
    // told the model to produce is in the TEXT block(s), not necessarily
    // content[0]. Concatenate every text block and parse that.
    const text = (data.content || [])
      .filter((block) => block.type === "text")
      .map((block) => block.text)
      .join("")
      .trim();

    if (!text) {
      return res.json({ say: "Sorry, I didn't get a usable answer that time.", action: null, task_complete: true });
    }

    // The model sometimes wraps JSON in markdown fences despite
    // instructions not to — strip those defensively before parsing.
    const cleaned = text.replace(/^```json\s*|^```\s*|```\s*$/g, "").trim();
    res.json(JSON.parse(cleaned));
  } catch (err) {
    res.status(500).json({ say: "Something went wrong.", action: null, task_complete: true });
  }
});

// Used by the premium "what am I looking at?" surroundings feature.
// Expects { image_base64, prompt } and returns { description }.
app.post("/describe", async (req, res) => {
  try {
    const response = await fetch("https://api.anthropic.com/v1/messages", {
      method: "POST",
      headers: {
        "content-type": "application/json",
        "x-api-key": process.env.ANTHROPIC_API_KEY,
        "anthropic-version": "2023-06-01",
      },
      body: JSON.stringify({
        model: "claude-sonnet-4-6",
        max_tokens: 300,
        messages: [
          {
            role: "user",
            content: [
              {
                type: "image",
                source: {
                  type: "base64",
                  media_type: "image/jpeg",
                  data: req.body.image_base64,
                },
              },
              { type: "text", text: req.body.prompt },
            ],
          },
        ],
      }),
    });
    const data = await response.json();
    const description = data.content?.[0]?.text ?? "I couldn't describe that.";
    res.json({ description });
  } catch (err) {
    res.status(500).json({ description: "Something went wrong describing that." });
  }
});

// Most hosting platforms (Render, Railway, etc.) assign a port via the
// PORT env var and route external traffic there — a hardcoded port
// would mean the platform's health check can never actually reach the
// app, and the deploy would look like it succeeded but never go live.
const PORT = process.env.PORT || 3000;
app.listen(PORT, () => console.log(`Listening on port ${PORT}`));
