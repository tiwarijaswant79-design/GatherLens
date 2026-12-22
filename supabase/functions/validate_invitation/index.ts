// Supabase Edge Function: validate and consume an event invitation.
// Deploy with Supabase CLI; set SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY in server secrets.

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
};

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  try {
    const authHeader = request.headers.get("Authorization");
    if (!authHeader) {
      return new Response(JSON.stringify({ error: "Authentication required" }), {
        status: 401,
        headers: { ...corsHeaders, "Content-Type": "application/json" },
      });
    }

    const body = await request.json();
    const token = String(body.invite ?? "").trim();
    if (!token) throw new Error("Invitation token is required");

    const tokenHash = await crypto.subtle.digest(
      "SHA-256",
      new TextEncoder().encode(token),
    );
    const hashHex = Array.from(new Uint8Array(tokenHash))
      .map((byte) => byte.toString(16).padStart(2, "0"))
      .join("");

    const supabase = createClient(
      Deno.env.get("SUPABASE_URL")!,
      Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
      { global: { headers: { Authorization: authHeader } } },
    );

    const { data, error } = await supabase.rpc("join_event_by_invitation", {
      p_token_hash: hashHex,
      p_display_name: String(body.display_name ?? "").trim() || null,
    });
    if (error) throw error;

    return new Response(JSON.stringify(data), {
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  } catch (error) {
    return new Response(JSON.stringify({ error: String(error.message ?? error) }), {
      status: 400,
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  }
});
