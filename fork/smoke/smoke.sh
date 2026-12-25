#!/bin/bash
# Installs the APK on a fresh emulator and uses it like a person would, with a small real model.
# Started by the "smoke_test" option of the Build APK workflow. Usage: smoke.sh app.apk [test.apk]
set -u
APK=$1
TEST_APK=${2:-}
PKG=com.newbeelearn.gallery
OUT=${OUT:-smoke-out}
API=http://127.0.0.1:18080/v1
mkdir -p "$OUT"
failures=0
ok() { echo "PASS  $*"; }
bad() { echo "FAIL  $*"; failures=$((failures + 1)); }

shot() {
  adb exec-out screencap -p > "$OUT/$1.png"
  if command -v convert > /dev/null; then
    # The middle of the screen, without the status bar and keyboard: one flat color means blank.
    local colors
    colors=$(convert "$OUT/$1.png" -gravity north -crop 100%x55%+0+150 +repage -resize 200x -format %k info:)
    ((colors > 8)) || bad "$1 is a blank screen"
  fi
  # Small copies in the log, for reading a run without downloading it.
  if command -v convert > /dev/null; then
    convert "$OUT/$1.png" -resize 360x -quality 55 "$OUT/$1.jpg"
    echo "SHOT $1 $(base64 -w0 "$OUT/$1.jpg")"
  fi
}
screen() {
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
  adb exec-out cat /sdcard/ui.xml 2> /dev/null
}
# Taps the first element whose text or description is exactly $1.
tap() {
  local bounds
  for _ in 1 2 3 4 5; do
    bounds=$(screen | tr '>' '\n' | grep -E "(text|content-desc)=\"$1\"" | head -1 |
      sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/')
    if [[ $bounds =~ ^[0-9] ]]; then
      read -r x1 y1 x2 y2 <<< "$bounds"
      adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
      sleep 2
      return 0
    fi
    sleep 2
  done
  echo "Not on screen: $1"
  screen | grep -oE '(text|content-desc)="[^"]+"' | head -40 | tr '\n' ' '
  return 1
}
waitfor() { # text seconds
  local end=$((SECONDS + $2))
  while ((SECONDS < end)); do
    screen | grep -qE "(text|content-desc)=\"[^\"]*$1" && return 0
    sleep 3
  done
  return 1
}

echo "== Model"
repo=litert-community/Qwen3-0.6B
file=$(curl -fsSL "https://huggingface.co/api/models/$repo" | jq -r '.siblings[].rfilename' |
  grep -E '\.litertlm$' | grep -viE 'qualcomm|mediatek|sm[0-9]|mt[0-9]|tensor|google|intel|web' | head -1)
echo "Using $repo/$file"
curl -fsSL -o model.litertlm "https://huggingface.co/$repo/resolve/main/$file" || bad "model download"
ls -l model.litertlm
cat > list.json <<JSON
{"models":[{"name":"Smoke-Test","modelId":"$repo","modelFile":"model.litertlm","commitHash":"main",
"description":"","sizeInBytes":$(stat -c %s model.litertlm),
"localModelFilePathOverride":"/data/local/tmp/model.litertlm",
"defaultConfig":{"topK":40,"topP":0.95,"temperature":0.7,"maxTokens":2048,"accelerators":"cpu"},
"taskTypes":["llm_chat","llm_prompt_lab"]}]}
JSON
adb push model.litertlm /data/local/tmp/model.litertlm > /dev/null
adb push list.json /data/local/tmp/model_allowlist_test.json > /dev/null
adb shell chmod 644 /data/local/tmp/model.litertlm /data/local/tmp/model_allowlist_test.json

echo "== Start"
adb root > /dev/null; sleep 3; adb wait-for-device
adb install -r "$APK" || bad "install"
for scale in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb shell settings put global $scale 0
done
adb logcat -c
# Counts every packet the app sends, except to the phone itself.
uid=$(adb shell pm list packages -U $PKG | tr -d '\r' | sed -n "s/^package:$PKG uid://p")
for table in iptables ip6tables; do
  adb shell $table -I OUTPUT ! -o lo -m owner --uid-owner "$uid" -j RETURN
done
packets() {
  for table in iptables ip6tables; do
    adb shell $table -nvxL OUTPUT | awk -v uid="$uid" '$0 ~ "owner UID match "uid {print $1; exit}'
  done | paste -sd+ | bc
}
if [[ -n $TEST_APK ]]; then
  adb install -r -t "$TEST_APK" > /dev/null || bad "install the device tests"
  adb shell pm list instrumentation
  adb shell am instrument -w -e class com.newbeelearn.gallery.SkillScriptTest \
    $PKG.test/androidx.test.runner.AndroidJUnitRunner | tee "$OUT/device-tests.txt"
  grep -q "^OK (1 test" "$OUT/device-tests.txt" && ok "skill scripts run" || bad "skill scripts run"
fi
adb shell am start -W -n $PKG/.ForkActivity || bad "launch"
waitfor "Smoke-Test" 40 && ok "chat screen with the model" || bad "chat screen with the model"
shot 1-chat
tap Models && waitfor "Smoke-Test" 10 && ok "models screen" || bad "models screen"
shot 2-models
tap More && waitfor "Instructions" 10 && ok "more screen" || bad "more screen"
shot 3-more

echo "== Server"
tap Server
tap "Start server"
tap Allow || true
waitfor "Running" 20 && ok "server started" || bad "server started"
shot 4-server
adb forward tcp:18080 tcp:8080
curl -sS -m 10 $API/models | tee /dev/stderr | jq -e '.data[0].id == "Smoke-Test"' > /dev/null &&
  ok "GET /models" || bad "GET /models"
ask() { curl -sS -m 300 $API/chat/completions -H 'Content-Type: application/json' -d "$1"; echo; }
ask '{"model":"Smoke-Test","temperature":0,"max_tokens":200,"messages":[{"role":"system","content":"You are brief. /no_think"},{"role":"user","content":"What is the capital of France? /no_think"}]}' | tee "$OUT/answer.json"
jq -e '.choices[0].message.content | test("Paris")' "$OUT/answer.json" > /dev/null && ok "answer" || bad "answer"
ask '{"stream":true,"temperature":0,"max_tokens":60,"stream_options":{"include_usage":true},"messages":[{"role":"user","content":"Count from 1 to 5. /no_think"}]}' > "$OUT/stream.txt"
tail -c 900 "$OUT/stream.txt"
grep -q 'data: \[DONE\]' "$OUT/stream.txt" && [ "$(grep -c '^data:' "$OUT/stream.txt")" -gt 4 ] && ok "streaming" || bad "streaming"
ask '{"temperature":0,"messages":[{"role":"user","content":"My name is Asha."},{"role":"assistant","content":"Hello Asha!"},{"role":"user","content":"What is my name? /no_think"}],"max_tokens":80}' | tee "$OUT/history.json"
jq -e '.choices[0].message.content | test("Asha")' "$OUT/history.json" > /dev/null && ok "history" || bad "history"
TOOLS='"tools":[{"type":"function","function":{"name":"get_weather","description":"Gets the current weather for a city","parameters":{"type":"object","properties":{"city":{"type":"string"}},"required":["city"]}}}]'
ask "{\"temperature\":0,\"max_tokens\":300,$TOOLS,\"messages\":[{\"role\":\"user\",\"content\":\"What is the weather in Pune right now? Use the tool. /no_think\"}]}" | tee "$OUT/tool.json"
jq -e '.choices[0] | .finish_reason == "tool_calls" and .message.tool_calls[0].function.name == "get_weather"' "$OUT/tool.json" > /dev/null && ok "tool call" || bad "tool call"
if call=$(jq -ce '.choices[0].message | select(.tool_calls)' "$OUT/tool.json"); then
  id=$(jq -r '.tool_calls[0].id' <<< "$call")
  ask "{\"temperature\":0,\"max_tokens\":200,$TOOLS,\"messages\":[{\"role\":\"user\",\"content\":\"What is the weather in Pune right now? /no_think\"},$call,{\"role\":\"tool\",\"tool_call_id\":\"$id\",\"content\":\"{\\\"temperature_c\\\": 31, \\\"sky\\\": \\\"clear\\\"}\"}]}" | tee "$OUT/toolresult.json"
  jq -e '.choices[0].message.content | test("31")' "$OUT/toolresult.json" > /dev/null && ok "tool result" || bad "tool result"
fi
ask '{"temperature":0,"max_tokens":200,"response_format":{"type":"json_schema","json_schema":{"name":"p","schema":{"type":"object","properties":{"name":{"type":"string"},"age":{"type":"integer"}},"required":["name","age"]}}},"messages":[{"role":"user","content":"Ravi is 34 years old. Extract the person. /no_think"}]}' | tee "$OUT/json.json"
jq -e '.choices[0].message.content | fromjson | .age == 34' "$OUT/json.json" > /dev/null && ok "JSON schema" || bad "JSON schema"
[ "$(curl -s -o /dev/null -w '%{http_code}' -H 'Origin: https://example.com' $API/models)" = 403 ] && ok "web pages are kept out" || bad "web pages are kept out"

# Closes the keyboard if it is open. Back would leave the app otherwise.
hidekeys() {
  adb shell dumpsys input_method | grep -q "mInputShown=true" && adb shell input keyevent BACK
  sleep 1
}
say() { # text with %s for spaces
  tap Message; adb shell input text "$1"
  # Sending before all of it has arrived would cut the message short.
  local whole=${1//%s/ }
  for _ in $(seq 10); do screen | grep -qF "text=\"$whole\"" && { tap Send; return; }; sleep 1; done
  bad "typed text arrived: $1"
  tap Send
}
# Waits for the reply to end: only then is there something to copy or try again.
reply() {
  for _ in $(seq "${1:-60}"); do screen | grep -q 'content-desc="Try again"' && return 0; sleep 3; done
  return 1
}

echo "== Chat"
tap Chat
say "Remember%sthis:%smy%slocker%snumber%sis%s4719.%s/no_think"
reply && ok "chat reply" || bad "chat reply"
hidekeys
shot 5-reply
echo "While the chat has a conversation open:"
ask '{"temperature":0,"max_tokens":30,"messages":[{"role":"user","content":"Say hi. /no_think"}]}' | tee "$OUT/both.json"
jq -e '.choices[0].message.content' "$OUT/both.json" > /dev/null && ok "API next to chat" || bad "API next to chat"
say "What%sis%smy%slocker%snumber?%s/no_think"
reply
hidekeys
shot 6-second-turn
# Once in the question and at least once in a reply to the second message.
answers=$(screen | tr '>' '\n' | grep -o 'text="[^"]*"' | sed -n '/What is my locker/,$p')
grep -q 4719 <<< "$answers" && ok "the chat remembers" || bad "the chat remembers: $answers"
# Off by default, so this also tests switching a skill on.
tap More; tap Skills
tap "Toggle calculate-hash" && ok "skill switched on" || bad "skill switched on"
shot 7-skills
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.ForkActivity > /dev/null; sleep 6
tap Chat
waitfor "What.s on your mind" 20 && ok "new chat after restart" || bad "new chat after restart"
tap Tools
field() { screen | tr '>' '\n' | grep 'class="android.widget.EditText"' | grep -oE '( text| focused|bounds)="[^"]*"' | tr '\n' ' '; echo; }
echo "Typing a long message piece by piece:"
tap Message
for piece in "Load%sthe%scalculate-hash%sskill.%s" "Then%scall%srun_js%swith%sskillName%s" "calculate-hash,%sscriptName%sindex.html" "%sand%sdata%s\\{\\\"text\\\":\\\"cat\\\"\\}.%s" "/no_think"; do
  adb shell input text "$piece"; sleep 3; field
done
shot 7-long-message
screen | grep -q "index.html and data .*cat.*no_think" && ok "long message" || bad "long message"
tap Send
reply 200 && ok "chat with tools" || bad "chat with tools"
hidekeys
shot 8-tools-reply
# The device test covers the script itself: this model is too small to get that call right.
screen | grep -q 'Loaded skill' && ok "skill loaded" || bad "skill loaded"
tap Chats && waitfor "Remember this" 10 && ok "history" || bad "history"
shot 9-history
adb shell input keyevent BACK; sleep 1

echo "== Privacy"
sent=$(packets)
echo "The app sent $sent packets to the network so far."
[ "$sent" = 0 ] && ok "no network traffic" || bad "no network traffic"

echo "== Dark theme and Labs"
adb shell cmd uimode night yes; sleep 3
shot 9-dark
adb shell am start -n $PKG/.ForkActivity > /dev/null; sleep 2
tap More
adb shell input swipe 500 1500 500 300; sleep 1
adb shell input swipe 500 1500 500 300; sleep 1
shot 10-labs
tap "Prompt Lab" && sleep 8 && ok "labs" || bad "labs"
shot 11-prompt-lab
tap OK
adb shell input keyevent BACK; sleep 1; adb shell input keyevent BACK; sleep 1; adb shell input keyevent BACK; sleep 2
shot 12-back

echo "== Other devices"
adb shell am start -n $PKG/.ForkActivity > /dev/null; sleep 2
tap Server
# Restarting the app above stopped the server.
tap "Allow other devices"; tap "Start server"
waitfor "Running" 20 || bad "server restarted"
tap "Show key"
key=$(screen | grep -oE 'text="sk-[^"]+"' | cut -d'"' -f2)
address=$(screen | grep -oE 'text="http://[0-9.]+:8080/v1"' | grep -v 127.0.0.1 | head -1 | cut -d'"' -f2)
echo "Address for other devices: $address"
ip=${address#http://}; ip=${ip%%:*}
# The emulator has no curl.
status() { # extra header
  printf 'GET /v1/models HTTP/1.1\r\nHost: %s:8080\r\n%sConnection: close\r\n\r\n' "$ip" "${1:-}" |
    adb shell "nc -w 5 $ip 8080" | head -1 | cut -d' ' -f2
}
[ -n "$address" ] && [ "$(status)" = 401 ] && ok "other devices need the key" || bad "other devices need the key: $(status)"
[ -n "$key" ] && [ "$(status "Authorization: Bearer $key"$'\r\n')" = 200 ] && ok "other devices with the key" || bad "other devices with the key"
tap "Hide key"
shot 13-other-devices

echo "== Health"
adb shell pidof $PKG > /dev/null && ok "still running" || bad "still running"
adb logcat -d > "$OUT/logcat.txt"
if grep -qE "FATAL EXCEPTION|Fatal signal|ANR in $PKG" "$OUT/logcat.txt"; then
  bad "crashes"
  grep -E -A25 "FATAL EXCEPTION|Fatal signal|ANR in $PKG" "$OUT/logcat.txt" | head -90
else
  ok "no crashes"
fi
grep -E " (E|W) +(Fork|AGLlm|AGDefault)" "$OUT/logcat.txt" | head -30
echo "$failures failed"
exit $((failures > 0))
