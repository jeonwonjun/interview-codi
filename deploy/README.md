# 한 대의 서버에서 면접코디 실행하기

작은 비공개 시연을 위한 구성이다. 웹과 API는 같은 주소를 쓴다. Caddy만 포트를 열고 Spring Boot와 PostgreSQL은 내부 네트워크에서 통신한다. 개발용 루트 `compose.yaml`과 별도 프로젝트다. 기존 개발 DB를 연결하지 않는다.

## 1. 실행 파일 만들기

저장소 루트에서 Java 25와 프로젝트에 맞는 Node.js, npm으로 빌드한다. 빌드한 곳과 실행할 서버가 다르면 아래 산출물과 `deploy/`를 같은 상대 경로로 옮긴다. 개발용 환경 파일이나 실제 사용자 자료는 복사하지 않는다.

```sh
(cd backend && ./gradlew bootJar)
(cd frontend && npm ci && npm run build)
```

- `backend/build/libs/backend-0.0.1-SNAPSHOT.jar`와 `frontend/dist/`가 필요하다. 버전 변경 시 Dockerfile과 Dockerfile.dockerignore도 갱신한다.
- 서버에는 Docker와 Compose가 필요하다. `deploy/.env.example`을 새 서버의 `deploy/.env`로 복사해 권한을 600으로 제한한다. 기존 환경 파일은 덮어쓰지 않는다.
- DB 관리자와 앱 비밀번호는 다르게 정한다. 새 DB 볼륨에서만 초기 계정이 생성된다. 비밀번호를 교체할 때는 DB의 실제 계정도 함께 변경한다.
- 카카오 REST API 키와 Client Secret, 탈퇴용 앱 어드민 키를 같은 앱에서 준비한다. 실제 도메인에서 `https://도메인/login/oauth2/code/kakao`를 복귀 주소로 등록한다. [카카오 연결 해제 안내](https://developers.kakao.com/docs/ko/kakaologin/rest-api#unlink)를 참고한다.
- [카카오 회원 탈퇴 시 정보 파기 안내](https://developers.kakao.com/docs/ko/kakaologin/common)에 따르면 회원번호를 포함한 개인정보를 탈퇴 뒤에도 보관하려면 동의가 필요하다. 현재는 30일 보관 안내만 있다. 실제 회원을 받기 전에 보관 동의와 미동의 시 파기 절차를 확정하고 구현한다.
- 이 구성은 질문·피드백과 음성 인식에 OpenAI를 사용한다. 실제 사용자 자료를 받기 전 사용할 모델, 전송·보관 안내, 예산 및 호출 한도를 확인한다. 키는 서버에서만 읽는다. 환경 파일과 값이 풀린 Compose 전체 설정을 공유하지 않는다.

## 2. 시작과 확인

기본 주소는 루프백으로 제한한 `https://localhost:8443`이다. 실제 서비스는 서버를 가리키는 도메인만 `CODI_HOST`에 넣고, `CODI_BIND`를 서버 수신 주소로, HTTP와 HTTPS 포트를 각각 80과 443으로 지정한다. 외부에서는 웹 포트만 허용한다. 준비 전에는 인터넷에 열지 않는다.

```sh
codi_compose() {
  docker compose --env-file deploy/.env -f deploy/compose.yaml "$@"
}
codi_compose config -q
codi_compose up -d --build
codi_compose ps
codi_compose logs --tail 30 api
```

API가 시작되면 다음 중 해당 환경에서 점검한다. 로컬 인증서는 이 명령에만 지정한다.

```sh
codi_compose cp web:/data/caddy/pki/authorities/local/root.crt /tmp/codi-local-root.crt
CURL_CA_BUNDLE=/tmp/codi-local-root.crt sh deploy/check.sh https://localhost:8443
```

실서버에서는 `sh deploy/check.sh https://도메인`을 실행한다. 이 명령은 로그인 시작 응답까지만 확인한다. 별도 테스트 계정과 가상 자료로 아래를 확인한다.

1. 카카오 로그인 후 자료 없이 시작한다. 녹음·듣기·교정·재답변을 거쳐 종료하고 기록에서 두 답변을 확인한다.
2. API 교체 뒤 기존 세션으로 같은 기록과 녹음이 열리는지 확인한다. 실제 휴대폰에서 마이크 허용과 거부를 각각 확인한다.
3. PDF로 연습한 뒤 이력서를 삭제한다. 기존 인용문과 녹음은 열리고 원문과 추가 진행은 막혀야 한다. 연습 기록도 삭제하면 녹음이 열리지 않아야 한다.
4. 테스트 계정만 탈퇴한다. 앱 연결 해제와 모든 기기 로그아웃, 재가입 시 빈 기록을 확인한다.

## 3. 운영과 비용

- 기본 워커 두 개는 저사용량 시연용 가정이다. 동시 처리만 제한한다. 요청 총량이나 요금을 차단하지 않는다. 일일 비용은 입력·출력 토큰과 음성 사용량을 제공자 청구 내역과 대조한다. 공개 전 예산을 정하고 알림과 초과 시 차단 수단을 확인한다. 급증하면 API를 중지해 새 요청과 워커를 멈추고 키를 점검한다. 재개 전에 대기 중인 요청 수를 확인한다.
- `codi_compose logs --since 24h api`에서 오류 종류, 요청 종류별 실패, 처리 시간, 토큰 수를 본다. 카카오 코드, 쿠키, 답변, 원문, 녹음은 수집하지 않는다. 프록시·호스팅 로그의 URL 쿼리와 헤더 수집도 점검한다.
- 아래 집계로 지연과 실패를 확인한다. 서버 상태 확인 API는 DB와 외부 제공자 상태까지 보장하지 않는다.

```sh
codi_compose exec -T db psql -U postgres -d interview_codi <<'SQL'
SELECT kind, status, count(*), min(created_at) AS oldest
FROM ai_requests
WHERE status IN ('PENDING', 'RUNNING')
   OR (status = 'FAILED' AND updated_at >= now() - interval '24 hours')
GROUP BY kind, status;
SQL
```

- 삭제 직후 접근을 막는다. 삭제 후 30일을 초과한 자료는 매일 서울 시각 04시 파기 작업의 대상이다. `Purged data`와 `Data purge failed`를 확인한다. 실패 시 디스크 공간·권한을 점검한 후 다음 실행 결과를 확인한다.
- DB·녹음·인증서 볼륨은 서버 디스크에 있다. 별도 백업 작업은 포함하지 않았다. 실제 자료 수집 전에 DB와 녹음을 같은 시점으로 백업·복원하고 백업 만료 및 삭제 상태 재적용 절차를 정한다. 복구본에서 탈퇴·삭제한 자료가 다시 노출되지 않는지 확인한다. 서버 디스크 장애 시 별도 백업이 없으면 모두 잃는다.

## 4. 업데이트와 복구

현재 버전을 교체하기 전에 직전 이미지, 소스 버전, 설정 변경점과 Flyway 버전을 남긴다. 아래 명령은 기본 Compose 프로젝트 이름을 사용한다. 한 번도 배포하지 않은 서버에는 이전 이미지가 없다.

```sh
docker image tag interview-codi-release-api:latest interview-codi-release-api:previous
docker image tag interview-codi-release-web:latest interview-codi-release-web:previous
codi_compose up -d --build
```

문제가 생기면 새 쓰기를 중지한다. 기존 스키마와 직전 버전이 호환될 때만 직전 설정과 아래 이미지로 복귀한다.

```sh
codi_compose stop web api
docker image tag interview-codi-release-api:previous interview-codi-release-api:latest
docker image tag interview-codi-release-web:previous interview-codi-release-web:latest
codi_compose up -d --no-build --force-recreate --no-deps api web
```

V9 이후 CS 연습이 저장된 DB에서는 이전 버전이 새 시작 방식과 질문 출처를 읽지 못한다. 복귀 대상도 `CS`와 `CS_PRESET`을 처리할 수 있는지 확인한다.

스키마가 호환되지 않으면 서비스를 닫아 둔 채 수정 마이그레이션이나 별도 복원 환경에서 검증한다. 복귀 후 접속 점검과 녹음 재생을 반복한다. 운영 데이터 볼륨은 삭제하지 않는다.
