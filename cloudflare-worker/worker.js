/**
 * Allpick Interpreter - Phase 2 Premium AI Online Proxy (Cloudflare Worker)
 *
 * Secrets (configured via `wrangler secret put` or Cloudflare Dashboard -> Settings -> Variables):
 *   - GEMINI_API_KEY (required): Google AI Studio API key for ultra-fast blind audio -> translation
 *   - OPENAI_API_KEY (optional): OpenAI API key for natural AI TTS voice (falls back to device TTS if omitted)
 *   - APP_SHARED_SECRET (optional): Optional request header verification token
 *
 * Endpoints:
 *   - GET  /health         -> { ok: true, service: "allpick-interpreter-api", hasGemini, hasNaturalTts }
 *   - POST /api/interpret  -> { detectedLang: "A" | "B" | "noise", originalText, translatedText, audioBase64?, audioMime? }
 */

const GEMINI_MODEL = "gemini-3.5-flash-lite";

function corsHeaders() {
  return {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, X-App-Client, X-App-Secret",
    "Content-Type": "application/json; charset=utf-8",
  };
}

function jsonResponse(data, status = 200) {
  return new Response(JSON.stringify(data), { status, headers: corsHeaders() });
}

function arrayBufferToBase64(buffer) {
  const bytes = new Uint8Array(buffer);
  let binary = "";
  const chunkSize = 0x8000;
  for (let i = 0; i < bytes.length; i += chunkSize) {
    binary += String.fromCharCode.apply(null, bytes.subarray(i, i + chunkSize));
  }
  return btoa(binary);
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders() });
    }

    if (url.pathname === "/health" || url.pathname === "/") {
      return jsonResponse({
        ok: true,
        service: "allpick-interpreter-api",
        model: GEMINI_MODEL,
        hasGemini: Boolean(env.GEMINI_API_KEY),
        hasNaturalTts: Boolean(env.OPENAI_API_KEY),
      });
    }

    if (url.pathname === "/api/translate" && request.method === "POST") {
      if (env.APP_SHARED_SECRET) {
        const provided = request.headers.get("X-App-Secret") || "";
        if (provided !== env.APP_SHARED_SECRET) {
          return jsonResponse({ error: "Unauthorized" }, 401);
        }
      }
      if (!env.GEMINI_API_KEY) {
        return jsonResponse({ error: "GEMINI_API_KEY missing" }, 503);
      }
      let tBody;
      try {
        tBody = await request.json();
      } catch {
        return jsonResponse({ error: "Invalid JSON" }, 400);
      }
      const { text = "", sourceName = "Korean", targetName = "Russian" } = tBody || {};
      const cleanText = String(text).trim();
      if (!cleanText) return jsonResponse({ translatedText: "" });

      const tPrompt = [
        `Translate the following spoken ${sourceName} sentence into natural, polite, conversational ${targetName}.`,
        `Fix minor speech-recognition typos naturally from context. Do NOT explain or add quotes. Output ONLY the ${targetName} translation.`,
        `Text: ${cleanText}`,
      ].join("\n");

      const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${GEMINI_MODEL}:generateContent`;
      try {
        const gRes = await fetch(endpoint, {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            "x-goog-api-key": env.GEMINI_API_KEY,
          },
          body: JSON.stringify({
            contents: [{ role: "user", parts: [{ text: tPrompt }] }],
            generationConfig: { temperature: 0.1 },
          }),
        });
        if (!gRes.ok) {
          const detail = await gRes.text();
          return jsonResponse({ error: `Gemini ${gRes.status}`, detail: detail.slice(0, 300) }, 502);
        }
        const gJson = await gRes.json();
        const translatedText =
          gJson?.candidates?.[0]?.content?.parts?.[0]?.text?.trim() || "";
        return jsonResponse({ translatedText });
      } catch (err) {
        return jsonResponse({ error: String(err) }, 502);
      }
    }

    if (url.pathname !== "/api/interpret" || request.method !== "POST") {
      return jsonResponse({ error: "Not found" }, 404);
    }

    if (env.APP_SHARED_SECRET) {
      const provided = request.headers.get("X-App-Secret") || "";
      if (provided !== env.APP_SHARED_SECRET) {
        return jsonResponse({ error: "Unauthorized" }, 401);
      }
    }

    if (!env.GEMINI_API_KEY) {
      return jsonResponse(
        { error: "GEMINI_API_KEY secret is not configured on Cloudflare Worker." },
        503
      );
    }

    let body;
    try {
      body = await request.json();
    } catch {
      return jsonResponse({ error: "Invalid JSON body" }, 400);
    }

    const {
      audioBase64,
      mimeType = "audio/wav",
      langA = "ko",
      langB = "ru",
      langAName = "Korean",
      langBName = "Russian",
      wantNaturalVoice = false,
    } = body || {};

    if (!audioBase64 || typeof audioBase64 !== "string") {
      return jsonResponse({ error: "Missing audioBase64" }, 400);
    }

    const prompt = [
      `You are an ultra-fast, accurate bilingual live interpreter between Language A (${langAName}, code "${langA}") and Language B (${langBName}, code "${langB}").`,
      `Listen strictly to the audio clip.`,
      `1. If the audio contains only silence, background noise, breathing, coughing, throat clearing, sneezing, or unintelligible sounds, return {"detectedLang":"noise","originalText":"","translatedText":""}.`,
      `2. Otherwise identify whether the speaker spoke Language A ("A") or Language B ("B").`,
      `3. Transcribe verbatim in "originalText" and translate naturally & conversationally into the OTHER language in "translatedText".`,
      `4. Return ONLY valid JSON with keys: detectedLang ("A"|"B"|"noise"), originalText (string), translatedText (string).`,
    ].join("\n");

    const geminiEndpoint = `https://generativelanguage.googleapis.com/v1beta/models/${GEMINI_MODEL}:generateContent`;

    let parsed;
    try {
      const geminiRes = await fetch(geminiEndpoint, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-goog-api-key": env.GEMINI_API_KEY,
        },
        body: JSON.stringify({
          contents: [
            {
              role: "user",
              parts: [
                { inlineData: { mimeType, data: audioBase64 } },
                { text: prompt },
              ],
            },
          ],
          generationConfig: {
            temperature: 0.0,
            responseMimeType: "application/json",
          },
        }),
      });

      if (!geminiRes.ok) {
        const errText = await geminiRes.text();
        return jsonResponse(
          { error: `Upstream Gemini error (${geminiRes.status})`, detail: errText.slice(0, 300) },
          502
        );
      }

      const geminiJson = await geminiRes.json();
      const rawText =
        geminiJson?.candidates?.[0]?.content?.parts?.[0]?.text?.trim() || "";
      parsed = JSON.parse(rawText);
    } catch (err) {
      return jsonResponse(
        { error: "Failed to parse interpreter response", detail: String(err) },
        502
      );
    }

    const detectedLang =
      parsed.detectedLang === "A" || parsed.detectedLang === "B"
        ? parsed.detectedLang
        : "noise";
    const originalText = String(parsed.originalText || "").trim();
    const translatedText = String(parsed.translatedText || "").trim();

    if (detectedLang === "noise" || !originalText || !translatedText) {
      return jsonResponse({
        detectedLang: "noise",
        originalText: "",
        translatedText: "",
        audioBase64: null,
        audioMime: null,
      });
    }

    // Optional Tier-3 natural AI voice via OpenAI TTS (when OPENAI_API_KEY is configured)
    let outAudioBase64 = null;
    let outAudioMime = null;
    if (wantNaturalVoice && env.OPENAI_API_KEY) {
      try {
        const ttsRes = await fetch("https://api.openai.com/v1/audio/speech", {
          method: "POST",
          headers: {
            Authorization: `Bearer ${env.OPENAI_API_KEY}`,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            model: "tts-1",
            voice: detectedLang === "A" ? "nova" : "alloy",
            input: translatedText,
            response_format: "mp3",
          }),
        });
        if (ttsRes.ok) {
          const buf = await ttsRes.arrayBuffer();
          outAudioBase64 = arrayBufferToBase64(buf);
          outAudioMime = "audio/mpeg";
        }
      } catch {
        // Gracefully fall back to instant on-device TTS
      }
    }

    return jsonResponse({
      detectedLang,
      originalText,
      translatedText,
      audioBase64: outAudioBase64,
      audioMime: outAudioMime,
    });
  },
};
