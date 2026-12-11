#!/usr/bin/env bash
# End-to-end test against a running emulator:
#   installs the debug APK, starts the MCP server, injects real SMS through the emulator
#   console and exercises every messages tool over HTTP (adb forward), plus the official
#   MCP TypeScript SDK client and a UI smoke test with screenshots.
#
# Usage: scripts/e2e-emulator.sh <debug.apk> [output-dir]
set -uo pipefail

APK="$1"
OUT="${2:-e2e-output}"
PKG="dev.phonemcp.debug"
ACTIVITY="$PKG/dev.phonemcp.app.ui.MainActivity"
DEVICE_PORT=8765
LOCAL_PORT=18765
BASE="http://127.0.0.1:$LOCAL_PORT"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

mkdir -p "$OUT"
FAILURES=0
pass() { echo "PASS: $*"; }
fail() {
  echo "FAIL: $*"
  echo "::error title=E2E failure::$(echo "$*" | head -c 3000 | tr '\n' ' ')"
  FAILURES=$((FAILURES + 1))
}
check() { # description, command...
  local what="$1"; shift
  if "$@"; then pass "$what"; else fail "$what"; fi
}

rpc() { # method, params-json -> response body
  curl -s --max-time 120 -X POST "$BASE/mcp" \
    -H "Authorization: Bearer $TOKEN" \
    -H 'Content-Type: application/json' \
    -H 'Accept: application/json, text/event-stream' \
    -d "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"$1\",\"params\":$2}"
}
call_tool() { rpc tools/call "{\"name\":\"$1\",\"arguments\":$2}"; }
tool_text() { jq -r '.result.content[0].text // empty'; }
send_sms() { adb emu sms send "$1" "$2" >/dev/null; }
tap_text() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml "$OUT/ui-$2.xml" >/dev/null 2>&1
  local xy
  xy=$(python3 - "$OUT/ui-$2.xml" "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
for node in root.iter("node"):
    if node.get("text") == sys.argv[2]:
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
)
  [ -n "$xy" ] && adb shell input tap $xy
}
tap_text_wait() { # text, label: retries until the text is on screen
  for _ in $(seq 1 10); do
    tap_text "$1" "$2" && return 0
    sleep 1
  done
  return 1
}


echo "== install"
adb wait-for-device
adb logcat -c || true
adb install -r "$APK" || { fail "install"; exit 1; }
# Grant everything except SEND_SMS, which is used to test the permission gate first.
for p in READ_SMS READ_CONTACTS POST_NOTIFICATIONS; do
  adb shell pm grant "$PKG" "android.permission.$p" || fail "pm grant $p"
done

echo "== start"
adb shell am start -W -n "$ACTIVITY" >/dev/null
sleep 2
# The service is not exported, so start it the way a user does: the "Start server" button.
tap_text_wait "Start server" start || fail "Start server button not found"
adb forward "tcp:$LOCAL_PORT" "tcp:$DEVICE_PORT"
for _ in $(seq 1 30); do
  curl -sf "$BASE/health" >/dev/null && break
  sleep 1
done
check "health endpoint" curl -sf "$BASE/health"

TOKEN="$(adb shell run-as "$PKG" cat shared_prefs/phone_mcp_settings.xml | sed -n 's:.*<string name="token">\([^<]*\)</string>.*:\1:p' | tr -d '\r')"
[ -n "$TOKEN" ] && pass "read access token" || fail "read access token"

echo "== protocol"
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$BASE/mcp" -H 'Content-Type: application/json' -d '{"jsonrpc":"2.0","id":1,"method":"ping"}')
check "request without token is rejected ($code)" test "$code" = 401
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST "$BASE/mcp/$TOKEN" -H 'Content-Type: application/json' -d '{"jsonrpc":"2.0","id":1,"method":"ping"}')
check "token in URL path is accepted ($code)" test "$code" = 200

init=$(rpc initialize '{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"e2e","version":"1"}}')
echo "$init" > "$OUT/initialize.json"
check "initialize returns server info" test "$(echo "$init" | jq -r .result.serverInfo.name)" = "phone-mcp"
check "initialize returns instructions" grep -q "Messages connector" <<<"$(echo "$init" | jq -r .result.instructions)"

tools=$(rpc tools/list '{}')
echo "$tools" > "$OUT/tools.json"
for t in messages_list_conversations messages_read_conversation messages_search messages_wait_for_new messages_send messages_find_contact messages_get_attachment; do
  check "tools/list contains $t" grep -q "\"$t\"" <<<"$tools"
done
check "prompts/list contains summarize_unread_messages" grep -q summarize_unread_messages <<<"$(rpc prompts/list '{}')"

echo "== messages"
send_sms 5551234567 "Merhaba E2E test 4242"
send_sms 5559876543 "Şifreniz: 987654. Kimseyle paylaşmayın."
found=""
for _ in $(seq 1 20); do
  found=$(call_tool messages_search '{"query":"merhaba e2e"}' | tool_text)
  grep -q "Merhaba E2E test 4242" <<<"$found" && break
  sleep 2
done
echo "$found" > "$OUT/search.json"
check "messages_search finds an injected SMS" grep -q "Merhaba E2E test 4242" <<<"$found"

r=$(call_tool messages_search '{"query":"sifreniz","direction":"incoming","since":"1h"}' | tool_text)
check "messages_search folds Turkish accents" grep -q "987654" <<<"$r"

r=$(call_tool messages_list_conversations '{"limit":10}' | tool_text)
echo "$r" > "$OUT/conversations.json"
check "messages_list_conversations lists the sender" grep -q "5551234567" <<<"$r"

r=$(call_tool messages_read_conversation '{"contact":"5551234567"}' | tool_text)
echo "$r" > "$OUT/conversation.json"
check "messages_read_conversation by contact" grep -q "Merhaba E2E test 4242" <<<"$r"

r=$(call_tool messages_search '{"unread_only":true,"limit":5}' | tool_text)
check "messages_search unread_only" test "$(echo "$r" | jq '.count')" -ge 1

echo "== wait for new"
(call_tool messages_wait_for_new '{"timeout_seconds":45,"contains":"4711"}' > "$OUT/wait.json") &
WAIT_PID=$!
sleep 5
send_sms 5551234567 "Doğrulama kodunuz 4711"
wait "$WAIT_PID"
r=$(tool_text < "$OUT/wait.json")
check "messages_wait_for_new returns the new SMS" test "$(echo "$r" | jq -r '.received')" = "true"
check "messages_wait_for_new filter matched" grep -q "4711" <<<"$r"

r=$(call_tool messages_wait_for_new '{"timeout_seconds":2}')
check "messages_wait_for_new times out cleanly" test "$(echo "$r" | tool_text | jq -r '.received')" = "false"

echo "== permissions & sending"
r=$(call_tool messages_send '{"to":"5551234567","text":"E2E reply"}')
check "send is blocked without SEND_SMS" test "$(echo "$r" | jq -r '.result.isError')" = "true"
check "permission error explains what to do" grep -q "Permission not granted" <<<"$(echo "$r" | tool_text)"
adb shell pm grant "$PKG" android.permission.SEND_SMS
r=$(call_tool messages_send '{"to":"5551234567","text":"E2E reply from Phone MCP"}')
echo "$r" > "$OUT/send.json"
check "messages_send reports sent" test "$(echo "$r" | tool_text | jq -r '.status')" = "sent"
sleep 3
r=$(call_tool messages_search '{"query":"E2E reply from Phone MCP","direction":"outgoing"}' | tool_text)
check "sent SMS appears in the message store" test "$(echo "$r" | jq '.count')" -ge 1

r=$(call_tool messages_find_contact '{"name":"nobody-here"}')
check "messages_find_contact works without matches" test "$(echo "$r" | jq -r '.result.isError')" = "false"
r=$(call_tool messages_get_attachment '{"message_id":"sms:1","part_id":1}')
check "attachment tool rejects SMS ids" test "$(echo "$r" | jq -r '.result.isError')" = "true"
r=$(call_tool does_not_exist '{}')
check "unknown tool is a protocol error" test "$(echo "$r" | jq -r '.error.code')" = "-32602"

echo "== official MCP SDK client"
SDK_DIR="$(mktemp -d)"
(cd "$SDK_DIR" && npm init -y >/dev/null && npm install --silent @modelcontextprotocol/sdk >/dev/null 2>&1)
if NODE_PATH="$SDK_DIR/node_modules" node "$SCRIPT_DIR/e2e-sdk-client.mjs" "$BASE/mcp/$TOKEN" "$SDK_DIR" > "$OUT/sdk-client.txt" 2>&1; then
  pass "MCP SDK client session"
else
  fail "MCP SDK client session: $(tail -c 1500 "$OUT/sdk-client.txt")"
fi

echo "== UI"
adb shell am start -W -n "$ACTIVITY" >/dev/null
sleep 3
adb exec-out screencap -p > "$OUT/screen-server.png"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml "$OUT/ui-server.xml" >/dev/null 2>&1
check "UI shows the running server" grep -q 'text="Running"' "$OUT/ui-server.xml"
for tab in Connectors Activity Settings; do
  if tap_text "$tab" "before-$tab"; then
    sleep 2
    adb exec-out screencap -p > "$OUT/screen-$tab.png"
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml "$OUT/ui-$tab.xml" >/dev/null 2>&1
    pass "UI tab $tab opens"
  else
    fail "UI tab $tab not found"
  fi
done
check "Activity tab lists tool calls" grep -q "messages_search" "$OUT/ui-Activity.xml"
check "Connectors tab lists the messages connector" grep -q "Messages (SMS/MMS)" "$OUT/ui-Connectors.xml"

echo "== stop"
tap_text_wait "Server" stop-tab || fail "Server tab not found"
sleep 1
tap_text_wait "Stop" stop || fail "Stop button not found"
sleep 3
adb exec-out screencap -p > "$OUT/screen-stopped.png"
check "server stops" bash -c "! curl -sf --max-time 3 $BASE/health >/dev/null"

adb logcat -d > "$OUT/logcat.txt" || true
if grep -q "FATAL EXCEPTION" "$OUT/logcat.txt"; then
  fail "app crashed: $(grep -A 15 'FATAL EXCEPTION' "$OUT/logcat.txt" | head -40)"
else
  pass "no crashes in logcat"
fi

echo "== $FAILURES failure(s)"
exit $(( FAILURES > 0 ? 1 : 0 ))
