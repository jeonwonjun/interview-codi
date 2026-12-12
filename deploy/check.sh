#!/bin/sh
# 세션을 새로 만들지만 카카오로 이동하거나 사용자 데이터를 바꾸지 않는다.
set -eu
origin=${1%/}
case "$origin" in
    https://*) ;;
    *) echo '사용법: sh deploy/check.sh https://호스트[:포트]' >&2; exit 2 ;;
esac
request() {
    curl --silent --show-error --max-time 10 "$@"
}
check() {
    if ! grep -Fqi "$1"; then
        echo "확인 실패: $2" >&2
        exit 1
    fi
}
request -f "$origin/practices/1" | check 'id="root"' '연습 주소로 직접 접속'
request -f "$origin/api/health" | check '"UP"' '서버 응답'
test "$(request -o /dev/null -w '%{http_code}' "$origin/api/me")" = 401
test "$(request -o /dev/null -w '%{http_code}' -X POST -H 'Origin: https://other.invalid' "$origin/api/logout")" = 403
headers=$(request -D - -o /dev/null "$origin/oauth2/authorization/kakao")
printf '%s\n' "$headers" | check "redirect_uri=$origin/login/oauth2/code/kakao" '로그인 복귀 주소'
cookie=$(printf '%s\n' "$headers" | grep -i '^set-cookie: SESSION=')
for flag in Secure HttpOnly SameSite=Lax; do
    printf '%s\n' "$cookie" | check "$flag" "세션 $flag"
done
echo '웹 경로, 서버 응답, 인증·출처 제한, 카카오 복귀 주소, 세션 쿠키 확인 완료'
