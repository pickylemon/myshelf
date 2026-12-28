# MyShelf 운영 환경 HTTPS 구축

> 작업 브랜치: `infra/https-setup`  
> 정리 시점: 2026-12-18, 운영 배포 전

## **1. 작업 배경 및 목적**

Refresh Token을 쿠키로 전달하는 인증 구조를 구현하면서 `Secure`, `HttpOnly`, `SameSite` 등의 쿠키 보안 속성과 CSRF 방어 정책을 검토하였다.

이 과정에서 운영 환경의 HTTPS 통신을 지원할 필요가 생겼으며, 이를 위해 다음과 같은 인프라 작업을 진행하였다.

- EC2 고정 공인 IP 확보
- 도메인 구매 및 DNS 레코드 등록
- Certbot 설치 및 Let's Encrypt TLS 인증서 발급
- Nginx 기반 리버스 프록시 구성
- 프론트엔드 정적 파일 수동 배포
- 기존 CI/CD 연동 및 롤백 정책 검토

## **2. 전체 인프라 구성**

최종적으로 구축하고자 하는 구조는 다음과 같다.

목표 구성도 — DNS 조회 이후 클라이언트는 EC2의 공인 IP로 직접 HTTPS 요청을 전송한다.

Nginx가 외부 HTTPS 요청을 받아 TLS 암호화를 해제하고, Docker 내부 네트워크를 통해 Spring Boot 애플리케이션으로 HTTP 요청을 전달하는 구조이다.

```mermaid
flowchart TD
    A["Client (Browser)"]
    D["DNS - myshelf.kr"]

    A -. DNS 조회 .-> D
    D -. Elastic IP 반환 .-> A

    subgraph EC2
        N["Nginx"]
        T["TLS 인증서"]
        S["Spring Boot"]
        P["PostgreSQL"]
        R["Redis"]

        T -. 인증서 참조 .-> N
        N -->|HTTP| S
        S --> P
        S --> R
    end

    A -->|HTTPS :443| N
```

## **3. EC2 Elastic IP 할당 및 연결**

### **기존 문제**

EC2에 자동 할당된 공인 IPv4 주소는 인스턴스를 중지한 후 다시 시작하면 변경될 수 있다.

도메인의 DNS 레코드가 특정 IP 주소를 가리키도록 설정할 예정이므로, 변경되지 않는 공인 IP 주소가 필요하다.

### **작업 내용**

AWS EC2에서 Elastic IP를 할당하고 기존 MyShelf 인스턴스에 연결하였다.

| 구분 | 자동 할당 Public IP | Elastic IP |
| --- | --- | --- |
| 인스턴스 중지 후 시작 | 변경될 수 있음 | 유지 |
| 관리 주체 | AWS 자동 할당 | 사용자 직접 관리 |
| 다른 인스턴스로 재연결 | 불가능 | 가능 |
| 공인 IPv4 사용 요금 | 발생 | 발생 |

Elastic IP는 AWS 계정에 할당되는 고정 공인 IPv4 주소이다. 인스턴스와 IP 주소의 수명주기를 분리하여 관리할 수 있다.

기존에도 공인 IPv4 주소 사용 요금이 발생하고 있었으므로, 공인 IPv4 주소 하나를 Elastic IP로 대체하는 것 자체가 추가적인 주소 사용 요금을 의미하지는 않는다.

## **4. 도메인 구매 및 DNS 레코드 등록**

### **도메인 구매**

운영 서비스에 사용할 도메인 `myshelf.kr`을 구매하였다.

도메인은 IP 주소 대신 사람이 기억하기 쉬운 이름으로 서버에 접근할 수 있도록 한다.

### **DNS 레코드 등록**

구매한 도메인이 EC2의 Elastic IP를 가리키도록 A 레코드를 등록하였다.

| 항목 | 설정값 |
| --- | --- |
| 레코드 유형 | A |
| 호스트 | @ (루트 도메인) |
| 도메인 | myshelf.kr |
| 대상 | EC2 Elastic IP |

A 레코드는 도메인 이름을 IPv4 주소에 대응시키는 DNS 레코드이다.

```mermaid
sequenceDiagram
    participant C as Client
    participant D as DNS Resolver
    participant E as EC2

    C->>D: myshelf.kr의 IP 주소 조회
    D-->>C: Elastic IP 반환
    C->>E: 반환받은 IP로 요청
    E-->>C: 응답
```

DNS 서버가 애플리케이션 요청을 중계하는 것이 아니라, 클라이언트가 접속할 서버의 IP 주소를 알아낼 수 있도록 한다.

**확인 명령어**

```bash
nslookup myshelf.kr
```

또는

```bash
dig myshelf.kr A +short
```

조회 결과가 할당한 Elastic IP와 일치하는지 확인한다.

## **5. Let's Encrypt와 Certbot**

HTTPS 통신을 지원하기 위해 Let's Encrypt에서 TLS 인증서를 발급받기로 하였다.

| 구분 | 역할 |
| --- | --- |
| Let's Encrypt | 무료 TLS 인증서를 발급하는 인증 기관(CA) |
| Certbot | 인증서 발급 및 갱신을 자동화하는 ACME 클라이언트 |
| ACME | 인증서 발급 및 도메인 제어권 검증을 자동화하는 프로토콜 |
| Nginx | 발급받은 인증서를 사용하여 HTTPS 통신을 처리하는 웹 서버 |

Let's Encrypt와 Certbot은 서로 다른 역할을 수행한다.

Certbot이 Let's Encrypt에 인증서 발급을 요청하고, 도메인 제어권 검증을 수행한 뒤 발급된 인증서를 서버에 저장한다.

따라서 Let's Encrypt 홈페이지에서 인증서를 직접 내려받을 필요가 없다.

## **6. Certbot 설치 및 TLS 인증서 발급**

### **1) 인증서 발급 방식**

Nginx가 아직 실행되지 않은 상태였으므로 Certbot의 `standalone` 방식을 사용하였다.

Standalone 방식은 Certbot이 자체적으로 임시 HTTP 서버를 실행하여 도메인 제어권을 검증하는 방식이다.

### **2) 도메인 제어권과 HTTP-01 Challenge**

인증 기관(CA)은 인증서를 요청한 사람이 해당 도메인을 실질적으로 제어할 수 있는지 검증한 후 TLS 인증서를 발급한다.

여기서 도메인 제어권은 법적인 소유권이 아니라, 해당 도메인의 DNS 레코드 또는 웹 서버의 응답을 제어할 수 있는 권한을 의미한다.

ACME 프로토콜은 이러한 검증을 자동화하기 위한 여러 Challenge 방식을 정의한다.

| 검증 방식 | 검증 원리 |
| --- | --- |
| HTTP-01 | 지정된 HTTP 경로에서 검증값을 반환 |
| DNS-01 | 지정된 DNS TXT 레코드에 검증값을 등록 |
| TLS-ALPN-01 | TLS 핸드셰이크를 통해 제어권을 증명 |

MyShelf에서는 HTTP-01 방식을 사용하였다.

HTTP-01의 핵심은 검증값을 알고 있는지를 확인하는 것이 아니라, **해당 도메인이 가리키는 웹 서버에서 지정된 검증값을 반환할 수 있는지를 확인하는 것**이다.

DNS 레코드는 권한을 가진 관리자에 의해 설정되므로, 인증 기관은 해당 도메인이 가리키는 서버의 응답을 제어할 수 있다는 사실을 도메인 제어권의 증거로 활용한다.

```mermaid
flowchart TD
    A["도메인 관리자"]
    B["DNS A 레코드"]
    C["EC2 Elastic IP"]
    D["Certbot 임시 웹 서버"]

    A -->|DNS 설정 권한| B
    B -->|IP 매핑| C
    C -->|80번 포트| D
```

### **3) EC2 보안 그룹 설정**

HTTP-01 Challenge를 수행하기 위해 TCP 80번 포트를 일시적으로 개방하였다.

Let's Encrypt의 검증 서버가 `myshelf.kr`의 80번 포트에 접근할 수 있어야 하기 때문이다.

보안 그룹에서 80번 포트를 개방하는 것은 외부 통신을 허용하는 행위일 뿐, HTTP 요청을 처리하는 프로세스를 실행하는 것은 아니다.

HTTP-01 검증을 수행하려면 다음 두 조건을 충족해야 한다.

- 외부에서 서버의 80번 포트에 접근할 수 있어야 한다.
- 지정된 경로의 HTTP 요청을 처리하고 검증값을 반환할 프로세스가 존재해야 한다.

당시 MyShelf에서는 Nginx가 실행되지 않았으므로 Certbot의 Standalone 방식을 사용하여 임시 웹 서버를 실행하였다.

인증서 발급이 완료되면 해당 임시 웹 서버는 종료된다.

단, TLS 인증서 발급에 웹 서버가 반드시 필요한 것은 아니다. DNS-01과 같이 웹 서버 없이도 도메인 제어권을 검증할 수 있는 방식이 존재한다.

### **4) 인증서 발급 명령어**

EC2에 Certbot을 설치한 후 다음 명령어를 실행하였다.

```
sudo certbot certonly --standalone -d myshelf.kr
```

| 옵션 | 의미 |
| --- | --- |
| `certonly` | 인증서만 발급받고 웹 서버 설정은 변경하지 않음 |
| `--standalone` | Certbot 자체 임시 HTTP 서버 사용 |
| `-d` | 인증서를 발급받을 도메인 지정 |

### **5) HTTP-01 Challenge의 검증 원리**

Certbot과 Let's Encrypt는 ACME 프로토콜을 통해 인증서 발급 및 검증 절차를 수행한다.

#### **1. ACME 계정 등록**

Certbot은 ACME 계정의 공개키와 개인키를 생성하고, 공개키를 Let's Encrypt에 등록한다.

개인키는 Certbot이 보관하며 ACME 요청의 서명에 사용한다.

#### **2. Challenge 토큰 발급**

Let's Encrypt는 인증서 발급 요청을 받으면 무작위 Challenge 토큰을 생성하여 Certbot에 전달한다.

이 시점에서 양측이 알고 있는 정보는 다음과 같다.

| 정보 | Certbot | Let's Encrypt |
| --- | --- | --- |
| ACME 계정 공개키 | O | O |
| ACME 계정 개인키 | O | X |
| Challenge 토큰 | O | O |

#### **3. Key Authorization 생성**

ACME 프로토콜은 검증용 응답값인 Key Authorization의 생성 방식을 정의하고 있다.

```jsx
Key Authorization =
    token + "." + base64url(Thumbprint(accountKey))
```

Thumbprint는 공개키의 정규화된 정보를 해싱하여 얻은 지문이다.

Certbot과 Let's Encrypt는 동일한 토큰과 공개키를 알고 있으므로 동일한 검증값을 독립적으로 계산할 수 있다.

#### **4. HTTP 요청을 통한 검증**

Certbot은 임시 웹 서버를 실행하고 지정된 경로에서 Key Authorization을 반환하도록 구성한다.

요청 주소 예시:

```
http://myshelf.kr/.well-known/acme-challenge/abc123
```

HTTP 응답 예시:

```
HTTP/1.1 200 OK
Content-Type: text/plain

abc123.xyz789
```

Certbot이 검증 준비 완료를 통보하면 Let's Encrypt는 해당 도메인의 DNS를 직접 조회하여 HTTP 검증 요청을 전송한다.

중요한 점은 **인증서를 신청한 컴퓨터의 주소가 아니라, 인증서를 신청한 도메인의 주소로 검증 요청을 전송한다는 것**이다.

제3자도 타인의 도메인에 대한 인증서 발급 요청, Challenge 토큰 수신, 검증값 계산 및 준비 완료 통보까지는 수행할 수 있다.

하지만 해당 도메인의 웹 서버를 제어할 수 없다면 지정된 검증값을 반환할 수 없으므로 도메인 제어권 검증에 실패한다.

단, 검증 실패가 반드시 제어권이 없다는 의미는 아니다. 방화벽이나 서버 설정 오류로 인해 제어권을 증명하지 못한 경우도 존재한다.

### **6) 인증서 발급 과정**

```mermaid
sequenceDiagram
    participant C as Certbot (EC2)
    participant L as Let's Encrypt
    participant D as DNS

    C->>L: ACME 계정 공개키 등록 (최초)
    C->>L: myshelf.kr 인증서 발급 요청
    L-->>C: HTTP-01 Challenge 토큰 전달

    Note over C: Key Authorization 계산
    Note over L: 기대하는 Key Authorization 계산
    Note over C: 임시 HTTP 서버 실행 (80번 포트)

    C->>L: 검증 준비 완료
    L->>D: myshelf.kr IP 조회
    D-->>L: Elastic IP 반환

    L->>C: HTTP Challenge 검증 요청
    C-->>L: Key Authorization 반환

    Note over L: 기대값과 실제 응답값 비교
    Note over L: 도메인 제어권 검증 완료

    C->>L: 인증서 서명 요청 (CSR)
    L-->>C: TLS 인증서 발급
    Note over C: 인증서 저장 및 임시 서버 종료
```

Let's Encrypt는 해당 도메인을 제어할 수 있는지를 검증한 후 인증서를 발급한다.

### **7) 인증서 저장 위치**

Certbot의 기본 인증서 저장 경로는 다음과 같다.

```
/etc/letsencrypt/live/myshelf.kr/
├── cert.pem
├── chain.pem
├── fullchain.pem
└── privkey.pem
```

| 파일 | 역할 |
| --- | --- |
| `cert.pem` | 서버 인증서 |
| `chain.pem` | 중간 인증 기관의 인증서 체인 |
| `fullchain.pem` | 서버 인증서와 중간 인증서 체인 |
| `privkey.pem` | 서버의 개인키 |

Nginx에서는 일반적으로 `fullchain.pem`과 `privkey.pem`을 사용한다.

개인키는 외부에 노출되어서는 안 되며, Git 저장소에도 포함하지 않는다.

### **8) TLS 인증서의 유효기간 및 갱신**

TLS 인증서는 도메인 이름뿐만 아니라 IP 주소를 대상으로도 발급할 수 있다. 따라서 HTTPS 통신을 위해 도메인 구매가 반드시 필요한 것은 아니다.

Let's Encrypt는 도메인 기반 인증서와 공인 IP 기반 인증서를 모두 지원한다.

| 구분 | 기본 도메인 기반 인증서 | IP 기반 인증서 |
| --- | --- | --- |
| 인증 대상 | 도메인 이름 | IP 주소 |
| 유효기간(2026년 12월 기준) | 90일 | 160시간(약 6.7일) |
| 도메인 필요 여부 | 필요 | 불필요 |
| HTTP-01 검증 | 가능 | 가능 |
| DNS-01 검증 | 가능 | 불가능 |

MyShelf에서는 도메인 기반 인증서를 발급받았다. 실제 발급된 인증서의 만료일은 **2027년 3월 16일**이다.

실제 발급된 인증서 정보 및 만료일은 다음 명령어로 확인할 수 있다.

```
sudo certbot certificates
```

TLS 인증서는 유효기간이 존재하므로 주기적인 갱신이 필요하다.

Standalone 방식으로 인증서를 갱신할 경우 Certbot이 다시 80번 포트를 사용해야 한다. 따라서 Nginx가 실행 중인 운영 환경에서는 포트 충돌을 고려한 갱신 전략을 수립해야 한다.

장기적으로는 인증서 자동 갱신 및 갱신된 인증서를 Nginx에 반영하는 절차가 필요하다.

※ Let's Encrypt의 인증서 유효기간은 향후 정책에 따라 변경될 수 있다.

## **7. Nginx 기반 운영 환경 구성**

### **1) 운영 환경에만 Nginx를 추가한 이유**

개발 환경에서는 Vite 개발 서버의 프록시를 활용하고, 운영 환경에서는 Nginx가 프론트엔드 정적 파일 제공과 API 요청 전달을 담당하도록 구성하였다.

| 구분 | 개발 환경 | 운영 환경 |
| --- | --- | --- |
| 프론트엔드 제공 | Vite 개발 서버 | Nginx 정적 파일 제공 |
| API 프록시 | Vite Proxy | Nginx Reverse Proxy |
| 통신 | 로컬 HTTP | 외부 HTTPS, Docker 내부 HTTP |

프론트엔드가 `/api/...`와 같은 상대 경로로 요청하면 환경별로 API 서버 주소를 하드코딩할 필요가 없다. 실제 프론트엔드 요청 경로는 운영 접속 테스트에서 확인한다.

### **2) Docker Compose 구성**

공통 `compose.yaml`에는 기존 app, postgres, redis를 유지하고 `compose.prod.yaml`에 Nginx 서비스를 추가하였다.

```yaml
nginx:
  image: nginx:stable-alpine
  restart: unless-stopped
  depends_on:
    - app
  ports:
    - "80:80"
    - "443:443"
  volumes:
    - /opt/myshelf/nginx/conf.d:/etc/nginx/conf.d:ro
    - /etc/letsencrypt:/etc/letsencrypt:ro
    - /opt/myshelf/frontend/dist:/usr/share/nginx/html:ro
    - /opt/myshelf/certbot/webroot:/var/www/certbot:ro
```

| 설정 | 의미 |
| --- | --- |
| `restart: unless-stopped` | 명시적으로 중지하지 않은 컨테이너의 재시작 정책 |
| `depends_on` | app을 먼저 시작하도록 의존 관계 지정. 애플리케이션 준비 완료까지 보장하지는 않음 |
| `ports` | EC2 호스트의 80, 443번 포트를 컨테이너에 게시 |
| `volumes` | 호스트의 설정, 인증서, 정적 파일을 컨테이너에 연결 |
| `:ro` | 컨테이너에서 마운트된 파일을 읽기 전용으로 사용 |

Certbot의 `live/` 인증서 파일은 일반적으로 `archive/`에 있는 실제 파일을 가리키는 심볼릭 링크이다. 따라서 두 경로의 관계가 유지되도록 `/etc/letsencrypt`를 마운트한다. 해당 디렉터리에는 개인키 등 민감한 파일도 포함되므로 접근 범위의 최소화는 후속 보안 개선 대상으로 고려한다.

Webroot 마운트는 향후 인증서 갱신을 위한 준비이며, 이것만으로 자동 갱신이 활성화되는 것은 아니다.

### **3) Nginx 설정의 핵심**

EC2의 `/opt/myshelf/nginx/conf.d/default.conf`에 설정을 작성하였다. 아래는 논의한 설정을 실제 도메인과 Compose 마운트 경로에 맞춰 정리한 예시이며, EC2 파일의 최종 내용과 일치하는지는 배포 전 확인한다.

```nginx
upstream myshelf_backend {
    zone myshelf_backend 64k;
    resolver 127.0.0.11 valid=10s;
    server app:8080 resolve;
}

server {
    listen 80;
    server_name myshelf.kr;
    return 308 https://myshelf.kr$request_uri;
}

server {
    listen 443 ssl;
    server_name myshelf.kr;

    ssl_certificate /etc/letsencrypt/live/myshelf.kr/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/myshelf.kr/privkey.pem;
    root /usr/share/nginx/html;

    location /api/ {
        proxy_pass http://myshelf_backend;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Proto $scheme;
    }

    location / {
        try_files $uri $uri/ /index.html;
    }
}
```

| 설정 | 역할 |
| --- | --- |
| `upstream` | 요청을 전달할 백엔드 서버 그룹 정의 |
| `zone` | upstream의 상태를 Nginx worker 간 공유 메모리에 저장 |
| `resolver`, `resolve` | Docker DNS를 통해 백엔드 주소를 동적으로 조회 |
| `server_name` | 요청을 처리할 가상 서버의 도메인 지정 |
| `return 308` | HTTP 요청을 HTTPS로 리다이렉트하며 요청 메서드와 본문 유지 |
| `ssl_certificate`, `ssl_certificate_key` | TLS 인증서 체인과 서버 개인키 지정 |
| `proxy_pass` | API 요청을 백엔드로 전달. 이 예시에서는 `/api/` 경로를 유지 |
| `X-Forwarded-Proto` | 외부 클라이언트가 사용한 프로토콜을 백엔드에 전달 |
| `try_files` | 정적 파일을 찾고, 없으면 SPA의 `index.html`로 전달 |

308 리다이렉트는 최초 HTTP 요청 자체를 암호화하지 않는다. 인증 정보가 포함된 요청은 처음부터 HTTPS로 전송해야 한다. Spring Boot가 외부 요청의 HTTPS 정보를 활용해야 한다면 Forwarded Header 처리 정책도 함께 검토한다.

### **4) TLS Termination과 요청 분기**

```mermaid
flowchart TD
    C["브라우저"] -->|HTTPS :443| N["Nginx: TLS Termination"]
    N -->|정적 파일 요청| F["React 빌드 결과물"]
    N -->|HTTP /api/...| A["Spring Boot app:8080"]
    A --> P["PostgreSQL"]
    A --> R["Redis"]
```

TLS 암호화 연결은 Nginx에서 종료되며, 백엔드에는 Docker 내부 네트워크를 통해 HTTP 요청을 전달한다. 정적 파일 요청은 Spring Boot를 거치지 않는다.

### **5) 컨테이너 교체와 Docker DNS**

CD 과정에서 app 컨테이너가 재생성되면 내부 IP 주소가 달라질 수 있다. Nginx가 시작 시점에 해석한 IP만 계속 사용한다면 교체 후 요청 전달이 실패할 수 있다.

Compose의 기본 네트워크에서 Docker 내장 DNS(`127.0.0.11`)는 서비스 이름 `app`을 해당 컨테이너의 IP 주소로 해석한다. `resolve`와 `resolver`를 사용하여 Nginx가 변경된 주소를 다시 조회하도록 구성한다. `valid=10s`는 DNS 응답의 캐시 유효기간을 지정한다.

```mermaid
flowchart LR
    N["Nginx"] -->|app 이름 조회| D["Docker DNS"]
    D -->|교체 후 새 IP 반환| N
    N -->|HTTP| A["새 app 컨테이너"]
```

이 설정은 주소 변경에 대응하기 위한 것이며 무중단 배포를 보장하지는 않는다. 사용 이미지의 Nginx 버전이 동적 upstream resolve를 지원하는지 실제 구동 시 확인한다(오픈소스 Nginx에서는 1.27.3부터 지원).

## **8. 프론트엔드 빌드 및 수동 배포**

현재 단계에서는 프론트엔드 배포 자동화보다 HTTPS 환경의 동작 검증을 우선하여 수동 배포를 선택하였다.

로컬 Vite 프로젝트에서 빌드한다.

```bash
npm run build
```

기본 빌드 출력 경로는 `dist/`이다. 별도 `build.outDir` 설정이 있다면 해당 경로를 사용한다. 운영 서버에는 소스 코드나 `node_modules`가 아니라 빌드된 정적 파일만 전달하면 된다.

EC2에서 전송 대상 디렉터리를 준비한다.

```bash
sudo mkdir -p /opt/myshelf/frontend/dist
sudo chown ubuntu:ubuntu /opt/myshelf/frontend/dist
```

상위 디렉터리는 경로 탐색 권한이 있다면 소유권을 변경할 필요가 없다. 전송 대상에만 쓰기 권한을 부여한다.

로컬에서 SCP로 빌드 결과물을 전송하였다. 다음은 전송 명령의 예시이다.

```bash
scp -i ~/.ssh/<key-file>.pem -r dist/. \
  ubuntu@myshelf.kr:/opt/myshelf/frontend/dist/
```

```mermaid
flowchart LR
    S["React 소스 코드"] -->|npm run build| D["dist/"]
    D -->|SCP| H["EC2 frontend/dist"]
    H -->|Bind Mount :ro| N["Nginx html 디렉터리"]
```

수동 전송은 기존 파일을 자동으로 정리하거나 원자적으로 교체하지 않는다. 반복 배포 시 정적 파일의 릴리스 관리 및 자동화는 후속 작업으로 고려한다.

## **9. 보안 그룹과 비공개 운영 정책**

서비스 완성 전에는 운영 환경을 공개하지 않고 개발자의 공인 IPv4 주소만 허용하기로 하였다.

| 포트 | 비공개 검증 기간 | 공개 운영 시 계획 |
| --- | --- | --- |
| 22 | 기존 제한 정책 유지 | 기존 제한 정책 유지 |
| 80 | My IP | HTTP 리다이렉트 및 HTTP-01 검증을 위한 접근 허용 |
| 443 | My IP | HTTPS 외부 접근 허용 |
| 8080 | 외부 차단 | 외부 차단 |
| 5432, 6379 | 외부 차단 | 외부 차단 |

AWS 콘솔의 My IP는 기기 식별자가 아니라 콘솔에 접속하는 네트워크의 외부 공인 IP 주소를 기준으로 한다. IPv4 `/32` 규칙으로 등록되며, 같은 공인 IP를 공유하는 다른 기기도 접근할 수 있다. 네트워크를 변경해 공인 IP가 달라지면 규칙을 직접 갱신해야 한다.

```bash
curl -4 https://checkip.amazonaws.com
```

보안 그룹에서 80, 443번 포트를 제한하더라도 이미 발급된 인증서는 유효기간까지 사용할 수 있다. 단, HTTP-01 검증 서버가 접근하지 못하므로 자동 갱신은 실패할 수 있다. 인증서 만료일인 2027년 3월 16일 이전에 갱신 구성을 완료해야 한다.

## **10. 기존 CI/CD와 Nginx 연동**

### **1) 기존 배포 구조 유지**

`infra/https-setup` 원격 브랜치의 CI/CD 워크플로와 배포 스크립트를 검토하였다. 기존 CI는 백엔드 이미지를 GHCR에 게시하고 다음 파일을 압축하여 S3에 커밋 SHA 단위로 게시한다.

```text
deploy.tar.gz
├── compose.yaml
├── compose.prod.yaml
├── deploy-ec2.sh
├── prepare-release-ec2.sh
└── activate-release-ec2.sh
```

CD는 main 브랜치 push로 실행된 CI가 성공하면 SSM을 통해 EC2에서 배포를 수행한다. PR CI나 수동 CI 실행만으로는 운영 배포가 이루어지지 않는다.

```mermaid
flowchart TD
    M["main 병합"] --> C["CI: 빌드 및 테스트"]
    C --> G["GHCR 이미지 게시"]
    G --> S["S3 배포 아티팩트 게시"]
    S --> D["CD: SSM Run Command"]
    D --> P["EC2: 릴리스 다운로드 및 검증"]
    P --> L["current 심볼릭 링크 전환"]
    L --> U["docker compose up -d"]
    U --> A["Spring Boot"]
    U --> N["Nginx"]
```

`deploy-ec2.sh`는 app만 지정하지 않고 전체 서비스를 실행한다.

```bash
"${COMPOSE[@]}" up -d
"${COMPOSE[@]}" ps
```

따라서 Nginx 서비스가 추가된 `compose.prod.yaml`이 S3를 통해 전달되면 기존 CI/CD에서 Nginx도 실행할 수 있다. 운영 릴리스 파일을 EC2에서 직접 수정할 필요는 없다.

단, Nginx 설정과 인증서, 프론트엔드 빌드 결과물은 현재 S3 배포 아티팩트에 포함되지 않으며 EC2 호스트에서 별도로 준비한다. 이 파일들의 변경과 롤백은 기존 릴리스 관리 범위 밖이다.

### **2) Spring Boot 포트 매핑 유지**

기존 `compose.yaml`은 다음과 같이 app의 호스트 포트를 루프백 주소에 바인딩한다.

```yaml
ports:
  - "127.0.0.1:8080:8080"
```

이 주소는 EC2 외부에 직접 공개되지 않으며, 배포 및 롤백 스크립트가 호스트에서 Spring Boot의 HTTP 응답을 검증하는 데 사용한다.

```bash
curl -fsS --max-time 3 -o /dev/null http://127.0.0.1:8080/v3/api-docs
```

Nginx는 Docker 내부 네트워크의 `app:8080`으로 접근하므로 이 호스트 포트 매핑을 사용할 필요가 없다. 그러나 기존 배포 검증을 유지하기 위해 포트 매핑은 제거하지 않는다.

### **3) 현재 배포 검증의 한계**

Compose 설정 검증(`config --quiet`)은 Nginx 설정 파일의 문법이나 HTTPS 응답까지 검사하지 않는다. 기존 CD 역시 Spring Boot의 상태만 검사하므로 Nginx가 비정상이어도 배포 성공으로 처리될 수 있다.

최초 배포 이후 Nginx 실행 상태, 설정 유효성, HTTPS 응답 및 API 전달을 별도로 검증한다. Nginx를 포함한 자동 상태 검증은 후속 개선 사항이다.

## **11. 컨테이너 구성 변경에 따른 롤백 개선**

### **1) 문제: 고아 컨테이너(Orphan Container)**

기존 릴리스에는 app, postgres, redis만 정의되어 있다. 신규 릴리스에서 Nginx 컨테이너가 생성된 뒤 배포가 실패하면 이전 Compose 파일과 백엔드 이미지를 복구하더라도 Nginx가 남을 수 있다.

`docker compose up`은 현재 Compose 파일에 없는 동일 프로젝트의 서비스 컨테이너를 기본적으로 자동 제거하지 않기 때문이다.

```mermaid
flowchart TD
    A["이전 릴리스: app, postgres, redis"] --> B["신규 릴리스: nginx 추가"]
    B --> F["배포 실패"]
    F --> R["이전 Compose 및 이미지 복구"]
    R --> O["nginx가 고아 컨테이너로 남을 수 있음"]
```

### **2) 해결 방안**

`activate-release-ec2.sh`의 `rollback()`에서 기존 Compose를 재적용하는 명령에 `--remove-orphans` 옵션을 추가한다.

기존:

```bash
"${compose[@]}" up -d --pull never || return 1
```

변경 예정:

```bash
"${compose[@]}" up -d --pull never --remove-orphans || return 1
```

| 옵션 | 역할 |
| --- | --- |
| `--pull never` | 롤백 시 새 이미지 다운로드 방지 |
| `--remove-orphans` | 현재 Compose 설정에 정의되지 않은 동일 프로젝트의 서비스 컨테이너 제거 |

이는 Nginx만을 제거하는 옵션이 아니라 이전 릴리스에 존재하지 않는 서비스 컨테이너를 정리하는 일반적인 방식이다. 동일 Compose 프로젝트에 별도로 관리하는 서비스가 있다면 함께 제거될 수 있으므로 적용 범위에 유의한다.

기존 롤백에서 유지되는 Compose 프로젝트 이름은 `myshelf`이다. 컨테이너 구성 복구를 위한 개선이며, DB 마이그레이션이나 호스트 파일의 롤백까지 보장하지 않는다.

권장 커밋 메시지:

```text
fix: 롤백 시 고아 컨테이너 제거
```

현재 문서 작성 시점에는 변경 방안을 확정했으며, 실제 커밋 및 롤백 실험 완료 여부는 확인하지 않았다.

## **12. 최초 운영 배포 및 검증 계획**

배포 전에 EC2의 `default.conf`가 실제 도메인 및 인증서 경로와 일치하는지, 프론트엔드 빌드 결과물이 존재하는지, 보안 그룹이 My IP로 제한되어 있는지 확인한다. PR CI 통과 후 main에 병합하면 기존 CD가 실행된다.

배포 완료 후 EC2에서 확인한다. 명령은 실제 배포 스크립트의 프로젝트 이름과 `current` 릴리스 경로를 기준으로 한다.

```bash
sudo docker compose -p myshelf --project-directory /opt/myshelf \
  --env-file /opt/myshelf/.env \
  -f /opt/myshelf/current/compose.yaml \
  -f /opt/myshelf/current/compose.prod.yaml ps
```

```bash
sudo docker compose -p myshelf --project-directory /opt/myshelf \
  --env-file /opt/myshelf/.env \
  -f /opt/myshelf/current/compose.yaml \
  -f /opt/myshelf/current/compose.prod.yaml exec nginx nginx -t
```

허용된 로컬 네트워크에서 확인한다.

```bash
curl -I http://myshelf.kr
curl -I https://myshelf.kr
```

HTTP 308 리다이렉트, 유효한 HTTPS 응답, 브라우저 화면 및 실제 API 요청을 확인한다. 후속 백엔드 배포 시 Nginx 재시작 없이 API 요청이 정상적으로 전달되는지도 검증한다.

## **13. 진행 현황 및 후속 작업**

### **완료된 작업**

- [x] EC2 Elastic IP 할당 및 연결
- [x] `myshelf.kr` 도메인 구매 및 DNS A 레코드 등록
- [x] Certbot 설치 및 TLS 인증서 발급
- [x] EC2에 Nginx `default.conf` 작성
- [x] `compose.prod.yaml`에 Nginx 구성 추가
- [x] 프론트엔드 빌드 및 SCP 전송
- [x] 기존 CI/CD 연동 가능 여부와 롤백 로직 검토

### **병합 및 배포 전후 검증**

- [ ] `--remove-orphans` 반영 및 커밋 확인
- [ ] 실제 Nginx 설정 및 인증서 경로 최종 확인
- [ ] 보안 그룹 My IP 제한 확인
- [ ] PR CI 통과 및 main 병합
- [ ] CD 성공 및 Nginx 실행 상태 확인
- [ ] HTTP 리다이렉트, HTTPS 및 API 동작 검증

### **후속 작업**

- [ ] Webroot 방식 등 TLS 자동 갱신 전략 확정 및 갱신 테스트
- [ ] 인증서 갱신 후 Nginx Reload 구성
- [ ] Nginx 상태 검증 자동화 및 롤백 검증
- [ ] 프론트엔드 및 Nginx 설정의 배포·버전 관리 개선
- [ ] Feature 6 인증 쿠키 및 CSRF 방어 정책의 HTTPS 환경 검증

현재는 HTTPS 구축에 필요한 자원 확보와 설정 작성, 정적 파일 배치까지 완료한 상태이다. 실제 운영 배포 및 통신 검증을 마치기 전까지 HTTPS 구축 완료로 판단하지 않는다.

## **14. 핵심 개념 요약**

| 기술 | 도입 목적 |
| --- | --- |
| Elastic IP | 서버의 공인 IP 주소 고정 |
| DNS A Record | 도메인 이름을 IPv4 주소에 대응 |
| Let's Encrypt / Certbot / ACME | TLS 인증서 발급 및 도메인 제어권 검증 |
| TLS Termination | 외부 HTTPS 암호화 연결을 Nginx에서 처리 |
| Reverse Proxy | API 요청을 내부 백엔드로 전달 |
| Docker DNS | 서비스 이름으로 변경 가능한 컨테이너 주소 조회 |
| Bind Mount | 호스트의 설정·인증서·정적 파일을 컨테이너에서 참조 |
| SPA Fallback | 클라이언트 측 라우팅을 위한 index.html 응답 |
| My IP | 공인 IP 기반의 외부 접근 제한 |
| Orphan Container | 현재 Compose 설정에 정의되지 않은 동일 프로젝트의 컨테이너 |
| `--remove-orphans` | 롤백 시 이전 릴리스에 없는 서비스 컨테이너 정리 |

## **15. 관련 프로젝트 코드**

- [compose.yaml](https://github.com/pickylemon/myshelf/blob/infra/https-setup/compose.yaml)
- [compose.prod.yaml](https://github.com/pickylemon/myshelf/blob/infra/https-setup/compose.prod.yaml)
- [CI workflow](https://github.com/pickylemon/myshelf/blob/infra/https-setup/.github/workflows/ci.yaml)
- [CD workflow](https://github.com/pickylemon/myshelf/blob/infra/https-setup/.github/workflows/cd.yaml)
- [deploy-ec2.sh](https://github.com/pickylemon/myshelf/blob/infra/https-setup/scripts/deploy-ec2.sh)
- [activate-release-ec2.sh](https://github.com/pickylemon/myshelf/blob/infra/https-setup/scripts/activate-release-ec2.sh)
