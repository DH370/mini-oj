#!/usr/bin/env bash
# End-to-end judge demo: requires a running MiniOJ server and a working Docker daemon.
# Usage: BASE_URL=http://127.0.0.1:8080 bash scripts/judge-demo.sh
set -u

BASE_URL="${BASE_URL:-http://127.0.0.1:8080}"
COOKIE_JAR="$(mktemp)"
trap 'rm -f "$COOKIE_JAR"' EXIT

USERNAME="demo_$(date +%s)"
PASSWORD="demo123"
PASS_COUNT=0
FAIL_COUNT=0

extract_csrf_from_hidden() {
    sed -n 's/.*name="_csrf" value="\([^"]*\)".*/\1/p' | head -n 1
}

json_field() {
    python3 -c 'import json,sys; d=json.load(sys.stdin); print(d.get(sys.argv[1],""))' "$1"
}

echo "==> Registering demo user $USERNAME"
register_page="$(curl -sS -c "$COOKIE_JAR" "$BASE_URL/register")" || { echo "FAIL: cannot reach $BASE_URL"; exit 1; }
csrf="$(printf '%s' "$register_page" | extract_csrf_from_hidden)"
if [ -z "$csrf" ]; then
    echo "FAIL: cannot find CSRF token on /register"
    exit 1
fi
reg_out="$(curl -sS -b "$COOKIE_JAR" -c "$COOKIE_JAR" -o /dev/null -w '%{http_code}' \
    -X POST "$BASE_URL/register" \
    --data-urlencode "username=$USERNAME" \
    --data-urlencode "password=$PASSWORD" \
    --data-urlencode "confirmPassword=$PASSWORD" \
    --data-urlencode "_csrf=$csrf")"
if [ "$reg_out" != "302" ]; then
    echo "FAIL: register returned HTTP $reg_out"
    exit 1
fi

echo "==> Logging in as $USERNAME"
login_page="$(curl -sS -b "$COOKIE_JAR" -c "$COOKIE_JAR" "$BASE_URL/login")"
csrf="$(printf '%s' "$login_page" | extract_csrf_from_hidden)"
if [ -z "$csrf" ]; then
    echo "FAIL: cannot find CSRF token on /login"
    exit 1
fi
login_out="$(curl -sS -b "$COOKIE_JAR" -c "$COOKIE_JAR" -o /dev/null -w '%{http_code}' \
    -X POST "$BASE_URL/login" \
    --data-urlencode "username=$USERNAME" \
    --data-urlencode "password=$PASSWORD" \
    --data-urlencode "_csrf=$csrf")"
if [ "$login_out" != "302" ]; then
    echo "FAIL: login returned HTTP $login_out"
    exit 1
fi

index_page="$(curl -sS -b "$COOKIE_JAR" "$BASE_URL/")"
DISCOVERED_ID="$(printf '%s' "$index_page" | grep 'A+B Problem' | grep -oE '/problems/[0-9]+' | head -n 1 | cut -d/ -f3)"
if [ -z "$DISCOVERED_ID" ]; then
    DISCOVERED_ID="$(printf '%s' "$index_page" | grep -oE '/problems/[0-9]+' | head -n 1 | cut -d/ -f3)"
fi
if [ -z "$DISCOVERED_ID" ]; then
    echo "FAIL: no public problem link found on $BASE_URL/"
    exit 1
fi

echo "==> Opening problem page $DISCOVERED_ID"
problem_page="$(curl -sS -b "$COOKIE_JAR" "$BASE_URL/problems/$DISCOVERED_ID")"
CSRF_TOKEN="$(printf '%s' "$problem_page" | sed -n 's/.*name="_csrf" content="\([^"]*\)".*/\1/p' | head -n 1)"
CSRF_HEADER="$(printf '%s' "$problem_page" | sed -n 's/.*name="_csrf_header" content="\([^"]*\)".*/\1/p' | head -n 1)"
PROBLEM_ID="$(printf '%s' "$problem_page" | sed -n 's/.*data-problem-id="\([0-9]*\)".*/\1/p' | head -n 1)"
if [ -z "$CSRF_TOKEN" ] || [ -z "$PROBLEM_ID" ]; then
    echo "FAIL: cannot parse CSRF token or problemId from /problems/$DISCOVERED_ID"
    exit 1
fi
[ -n "$CSRF_HEADER" ] || CSRF_HEADER="X-CSRF-TOKEN"

submit_and_expect() {
    local language="$1" source="$2" expected="$3" label="$4"
    local json_body http_resp id detail status result attempt

    json_body="$(python3 -c 'import json,sys; print(json.dumps({"problemId": int(sys.argv[1]), "language": sys.argv[2], "sourceCode": sys.argv[3]}))' "$PROBLEM_ID" "$language" "$source")"
    http_resp="$(curl -sS -b "$COOKIE_JAR" -X POST "$BASE_URL/api/submissions" \
        -H "Content-Type: application/json" \
        -H "$CSRF_HEADER: $CSRF_TOKEN" \
        -d "$json_body" \
        -w $'\n%{http_code}')"
    local http_code
    http_code="$(printf '%s' "$http_resp" | tail -n 1)"
    local body
    body="$(printf '%s' "$http_resp" | sed '$d')"
    if [ "$http_code" != "201" ]; then
        echo "[$label] FAIL: submit returned HTTP $http_code body=$body"
        FAIL_COUNT=$((FAIL_COUNT + 1))
        return
    fi
    id="$(printf '%s' "$body" | json_field id)"
    if [ -z "$id" ]; then
        echo "[$label] FAIL: no submission id in $body"
        FAIL_COUNT=$((FAIL_COUNT + 1))
        return
    fi

    status=""
    result=""
    for attempt in $(seq 1 60); do
        detail="$(curl -sS -b "$COOKIE_JAR" "$BASE_URL/api/submissions/$id")"
        status="$(printf '%s' "$detail" | json_field status)"
        result="$(printf '%s' "$detail" | json_field result)"
        if [ "$status" = "FINISHED" ]; then
            break
        fi
        sleep 1
    done

    if [ "$status" != "FINISHED" ]; then
        echo "[$label] FAIL: submission $id did not finish in 60s (status=$status)"
        FAIL_COUNT=$((FAIL_COUNT + 1))
    elif [ "$result" = "$expected" ]; then
        echo "[$label] PASS: submission $id result=$result"
        PASS_COUNT=$((PASS_COUNT + 1))
    else
        echo "[$label] FAIL: submission $id expected=$expected actual=$result"
        FAIL_COUNT=$((FAIL_COUNT + 1))
    fi
}

JAVA_AC='import java.util.*;
public class Main {
    public static void main(String[] args) {
        Scanner s = new Scanner(System.in);
        System.out.println(s.nextInt() + s.nextInt());
    }
}'

JAVA_WA='public class Main {
    public static void main(String[] args) {
        System.out.println(0);
    }
}'

PY_AC='a, b = map(int, input().split())
print(a + b)'

submit_and_expect JAVA "$JAVA_AC" AC "Java AC"
submit_and_expect PYTHON "$PY_AC" AC "Python AC"
submit_and_expect JAVA "$JAVA_WA" WA "Java WA"
submit_and_expect JAVA 'public class Main {' CE "Java CE"
submit_and_expect PYTHON 'raise RuntimeError("boom")' RE "Python RE"
submit_and_expect PYTHON 'while True: pass' TLE "Python TLE"
submit_and_expect PYTHON 'x = []
while True:
    x.append("x" * 1024 * 1024)' MLE "Python MLE"
submit_and_expect PYTHON 'while True:
    print("x" * 1000)' OLE "Python OLE"

echo "==> Summary: PASS=$PASS_COUNT FAIL=$FAIL_COUNT"
if [ "$FAIL_COUNT" -ne 0 ]; then
    exit 1
fi
