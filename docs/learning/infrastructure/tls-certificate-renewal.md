# TLS 인증서 자동 갱신 및 무중단 적용

## 1. 배경

최초 TLS 인증서는 Nginx가 실행되지 않은 상태에서 Certbot의 `standalone` 방식으로 발급받았다.

그러나 운영 환경에서는 Nginx가 80번 포트를 점유하고 있으므로 Certbot이 자체 HTTP 서버를 실행하면 포트 충돌이 발생한다.

이를 해결하기 위해 인증서 갱신 방식을 `webroot`로 전환한다.

## 2. Webroot 방식

| 방식 | HTTP-01 검증 처리 주체 | Nginx 중단 |
| --- | --- | --- |
| Standalone | Certbot의 임시 HTTP 서버 | 필요 |
| Webroot | 기존 웹 서버(Nginx) | 불필요 |

Webroot 방식에서는 Certbot이 검증 파일만 생성하고, Nginx가 해당 파일을 외부에 제공한다.

```mermaid
sequenceDiagram
    participant C as Certbot
    participant F as 공유 디렉터리
    participant N as Nginx
    participant L as Let's Encrypt

    C->>L: 인증서 갱신 요청
    L-->>C: Challenge 제공
    C->>F: 검증 파일 생성
    L->>N: HTTP 검증 요청
    N->>F: 검증 파일 조회
    N-->>L: 검증 응답
    L-->>C: 인증서 발급
```

Certbot이 별도의 HTTP 서버를 실행하지 않으므로 포트 충돌과 서비스 중단을 방지할 수 있다.

## 3. MyShelf 적용 구조

### Docker Bind Mount

기존 `compose.prod.yaml`에 구성된 바인드 마운트를 활용한다.

```yaml
volumes:
  - /etc/letsencrypt:/etc/letsencrypt:ro
  - /opt/myshelf/certbot/webroot:/var/www/certbot:ro
```

Certbot은 EC2 호스트에서 파일을 생성하고, Nginx 컨테이너는 바인드 마운트를 통해 해당 파일을 읽는다.

### Nginx 설정

ACME 검증 요청을 HTTPS 리다이렉트 대상에서 제외한다.

```nginx
server {
    listen 80;
    server_name myshelf.kr;

    location ^~ /.well-known/acme-challenge/ {
        root /var/www/certbot;
        try_files $uri =404;
    }

    location / {
        return 308 https://myshelf.kr$request_uri;
    }
}
```

HTTP-01 검증을 위해 EC2 보안 그룹의 80번 포트 접근을 허용해야 한다.

### Certbot 갱신 설정 변경

Certbot 2.3.0 이상에서는 기존 인증서를 유지하면서 갱신 설정을 변경할 수 있다.

```bash
sudo certbot reconfigure \
  --cert-name myshelf.kr \
  --webroot \
  --webroot-path /opt/myshelf/certbot/webroot
```

## 4. 인증서 갱신과 적용 자동화

인증서 파일이 갱신되더라도 Nginx가 메모리에 적재한 인증서는 자동으로 교체되지 않는다.

따라서 Certbot의 `Deploy Hook`을 이용하여 갱신 성공 이후 Nginx reload를 수행한다.

```mermaid
flowchart TD
    A["Certbot Timer"] --> B{"갱신 필요 여부"}
    B -->|No| C["종료"]
    B -->|Yes| D["Webroot 검증"]
    D --> E["인증서 갱신 성공"]
    E --> F["Deploy Hook 실행"]
    F --> G["Nginx 설정 검사"]
    G --> H["Nginx reload"]
    H --> I["신규 인증서 적용"]
```

- **Deploy Hook:** 인증서 발급 또는 갱신에 성공한 경우 실행된다.
- **Graceful Reload:** Master 프로세스를 유지하면서 새로운 Worker를 생성하고 기존 Worker를 점진적으로 종료한다.

컨테이너 전체를 재시작하지 않고 갱신된 인증서를 적용할 수 있다.

인증서의 생명주기는 애플리케이션 배포와 독립적이므로 GitHub Actions가 아닌 Certbot 자체 스케줄러를 활용한다.

## 5. 검증

자동 갱신 타이머 확인:

```bash
systemctl list-timers --all | grep certbot
```

인증서 모의 갱신 및 Deploy Hook 검증:

```bash
sudo certbot renew \
  --cert-name myshelf.kr \
  --dry-run \
  --run-deploy-hooks
```

실제 외부에 제공되는 인증서 확인:

```bash
openssl s_client \
  -connect myshelf.kr:443 \
  -servername myshelf.kr </dev/null 2>/dev/null \
  | openssl x509 -noout -dates
```

인증서 갱신 성공 여부와 Nginx 적용 여부는 별도로 검증해야 한다.

## 6. 핵심 학습 내용

- Webroot 방식은 기존 웹 서버를 활용하여 포트 충돌을 방지한다.
- Bind Mount를 통해 호스트와 컨테이너 간 검증 파일 및 인증서를 공유한다.
- 인증서 파일 갱신과 웹 서버의 인증서 적용은 별개의 작업이다.
- Deploy Hook과 Graceful Reload를 통해 서비스 중단 없는 인증서 갱신 구조를 구성할 수 있다.
- 인프라의 인증서 생명주기와 애플리케이션 배포 생명주기를 분리한다.

## 참고 자료

- [Certbot 공식 문서](https://eff-certbot.readthedocs.io/en/stable/using.html)
- [Let's Encrypt — Challenge Types](https://letsencrypt.org/docs/challenge-types/)
- [Nginx — Controlling nginx](https://nginx.org/en/docs/control.html)