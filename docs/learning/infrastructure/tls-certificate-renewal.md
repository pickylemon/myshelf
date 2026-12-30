# TLS 인증서 갱신 및 Nginx 무중단 적용

## 1. 다음 갱신 때 할 일

MyShelf는 HTTP-01 `webroot` 방식으로 인증서를 갱신한다. EC2의 Certbot 타이머는 주기적으로 갱신 필요 여부를 확인한다. 현재 운영 방침은 80번 포트를 평소 닫아두고 갱신할 때만 여는 것이므로, 만료 전에 아래 절차를 직접 진행한다. 443번 포트의 지정 IP 허용 규칙은 유지한다.

1. EC2에서 `sudo certbot certificates`로 `myshelf.kr` 인증서의 만료일을 확인한다.
2. EC2 보안 그룹에 HTTP TCP 80 인바운드 규칙을 임시로 추가한다. 현재 IPv4 구성에서는 소스를 `0.0.0.0/0`으로 지정한다.
3. EC2에서 `sudo certbot renew --cert-name myshelf.kr`를 실행한다. 갱신 시점이 됐다면 새 인증서를 발급받고 deploy hook이 Nginx를 reload한다. 아직 갱신 대상이 아니라는 결과가 나오면 인증서가 교체되지 않은 상태다.
4. 허용된 IP의 브라우저에서 `https://myshelf.kr`이 열리고 인증서의 만료일이나 일련번호가 바뀌었는지 확인한다. 확인을 마치면 이번에 추가한 80번 규칙을 삭제한다. 갱신 시점이 아니어서 포트를 다시 닫았다면 만료 전에 다시 확인한다.

모의 갱신이 필요할 때는 80번이 열린 상태에서 다음 명령을 실행한다.

~~~bash
sudo certbot renew --cert-name myshelf.kr --dry-run --run-deploy-hooks
~~~

`--dry-run`은 운영 인증서 교체 없이 HTTP-01 검증을 시험한다. `--run-deploy-hooks`를 붙이면 모의 갱신 성공 후 현재 운영 인증서를 대상으로 훅도 실행한다. 이때 브라우저로 확인하는 것은 reload 이후에도 HTTPS에 접속할 수 있는지다.

### 갱신 또는 reload가 실패하면

- HTTP-01 검증 실패 시 도메인의 DNS, 보안 그룹의 80번 규칙, Nginx의 ACME 경로와 webroot 마운트를 확인한다. Certbot 로그는 `sudo tail -n 100 /var/log/letsencrypt/letsencrypt.log`로 확인한다.
- 인증서 발급은 성공했는데 Nginx에 반영되지 않았다면 `sudo docker logs --tail 100 myshelf-nginx-1`로 로그를 확인한다. 원인을 해결한 뒤 훅을 직접 실행해 설정 검사와 reload를 재시도한다. 이 과정에 인증서 재발급은 필요하지 않다.
- Certbot 자동 실행 이력은 `sudo journalctl -u snap.certbot.renew.service`에서 확인한다.

**HTTP-01 경로 확인.** EC2에서 아래 명령으로 Nginx 컨테이너에 연결된 호스트 경로와 컨테이너 경로를 확인한다. `/opt/myshelf/certbot/webroot`가 `/var/www/certbot`에 연결돼 있어야 한다. 이어서 ACME 경로에 확인용 파일을 만든다.

~~~bash
sudo docker inspect myshelf-nginx-1 --format '{{json .Mounts}}'
sudo mkdir -p /opt/myshelf/certbot/webroot/.well-known/acme-challenge
printf 'acme-test\n' | sudo tee /opt/myshelf/certbot/webroot/.well-known/acme-challenge/myshelf-renewal-test
~~~

80번이 열린 상태에서 EC2 외부의 개발 PC에서 아래 명령을 실행한다. `-i`는 응답 헤더와 본문을 함께 보여 준다. `200 OK`와 본문 `acme-test`가 나오면 외부 요청으로 파일을 읽을 수 있다. `404`면 파일 경로와 마운트를, `308`이면 Nginx의 ACME 경로와 리다이렉트 설정을, 타임아웃이면 DNS와 80번 접근 정책을 확인한다.

~~~bash
curl -i --max-time 5 http://myshelf.kr/.well-known/acme-challenge/myshelf-renewal-test
~~~

테스트가 끝나면 EC2에서 확인용 파일을 삭제한다.

~~~bash
sudo rm /opt/myshelf/certbot/webroot/.well-known/acme-challenge/myshelf-renewal-test
~~~

디스크에 있는 인증서와 실제 제공되는 인증서가 같은지 확인하려면 아래 두 명령의 SHA-256 지문을 비교한다. 첫 번째는 EC2에서, 두 번째는 443번 접근이 허용된 환경에서 실행한다.

~~~bash
sudo openssl x509 -in /etc/letsencrypt/live/myshelf.kr/fullchain.pem \
  -noout -dates -serial -fingerprint -sha256

openssl s_client -connect myshelf.kr:443 -servername myshelf.kr </dev/null 2>/dev/null \
  | openssl x509 -noout -dates -serial -fingerprint -sha256
~~~

## 2. 최초 설정과 동작 원리

Elastic IP 할당, DNS 설정, Certbot 설치와 최초 인증서 발급은 [HTTPS 구축 기록](./https-setup.md)을 참고한다.

최초 발급 때는 Certbot의 `standalone` 임시 서버가 80번을 사용했다. 지금은 Nginx가 80번을 사용하므로, Certbot이 파일을 쓰고 Nginx가 직접 제공하는 `webroot` 방식으로 전환했다.

~~~mermaid
sequenceDiagram
    participant L as Let's Encrypt
    participant C as Certbot
    participant F as Webroot 디렉터리
    participant N as Nginx
    C->>L: 인증서 발급 또는 갱신 요청
    L-->>C: HTTP-01 검증 정보 제공
    alt Standalone
        Note over C: 임시 HTTP 서버가 80번 포트를 사용
        L->>C: 80번 포트로 검증 요청
        C-->>L: 검증 응답
    else Webroot
        C->>F: 검증 파일 저장
        L->>N: 80번 포트로 검증 요청
        N->>F: 파일 조회
        N-->>L: 검증 파일 반환
    end
    L-->>C: 검증 성공 후 인증서 발급
~~~

| EC2 호스트 경로 | Nginx 컨테이너 경로 | 용도 |
| --- | --- | --- |
| `/opt/myshelf/certbot/webroot` | `/var/www/certbot` | HTTP-01 검증 파일 |
| `/etc/letsencrypt` | `/etc/letsencrypt` | TLS 인증서와 개인 키 |

운영 Compose는 두 경로를 읽기 전용으로 마운트한다. 호스트의 Certbot은 파일을 쓸 수 있고, 컨테이너의 Nginx는 파일을 읽는다. Nginx의 80번 서버 블록은 ACME 경로에서 검증 파일을 제공하고 나머지 HTTP 요청을 `308`로 리다이렉트한다.

~~~nginx
location ^~ /.well-known/acme-challenge/ {
    root /var/www/certbot;
    try_files $uri =404;
}

location / {
    return 308 https://myshelf.kr$request_uri;
}
~~~

### Deploy hook과 graceful reload

EC2의 `/etc/letsencrypt/renewal-hooks/deploy/reload-nginx.sh`에 아래 훅을 설치했다.

~~~sh
#!/bin/sh
/usr/bin/docker exec myshelf-nginx-1 nginx -t && /usr/bin/docker exec myshelf-nginx-1 nginx -s reload
~~~

Certbot이 갱신에 성공하면 훅이 실행된다. `&&`는 설정 검사에 성공한 경우에만 reload를 실행한다. Nginx는 설정과 인증서를 읽은 새 워커를 시작하고, 기존 워커는 처리 중인 요청을 마친 뒤 종료한다. 이렇게 인증서 파일 갱신과 서비스 반영을 연결하면서 컨테이너를 계속 실행할 수 있다.

~~~mermaid
flowchart TD
    A["Certbot 타이머 또는 수동 renew"] --> B{"갱신 시점이 됐는가?"}
    B -->|"아니오"| C["기존 인증서 유지"]
    B -->|"예"| D["HTTP-01 검증 요청이 80번으로 들어옴"]
    D -->|"접속 또는 검증 실패"| E["갱신 실패 기록"]
    D -->|"검증 성공"| F["새 인증서를 디스크에 저장"]
    F --> G["Deploy hook에서 nginx -t 실행"]
    G -->|"검사 실패"| H["reload 중단 및 원인 확인"]
    G -->|"검사 성공"| I["Nginx에 reload 신호 전달"]
    I --> J["HTTPS에서 새 인증서가 제공되는지 확인"]
~~~

## 3. 2026-12-30 운영 검증 기록

| 검증 항목 | 관찰 결과 |
| --- | --- |
| 초기 상태 | Certbot `5.12.1`, `authenticator = standalone`, deploy 훅 디렉터리 비어 있음 |
| Certbot 일정 | Snap의 `snap.certbot.renew.timer`에서 다음 실행 일정 확인 |
| HTTP 리다이렉트 | EC2 내부 요청에서 HTTP `308`과 HTTPS `Location` 헤더 확인 |
| Webroot 전환 | `reconfigure` 성공 후 `authenticator = webroot` 확인 |
| 모의 갱신과 훅 | `--dry-run --run-deploy-hooks` 성공. Nginx 설정 검사 통과와 reload 신호 로그 확인 |
| 실제 갱신 | `--force-renewal`로 운영 인증서 재발급 확인 |
| 운영 반영 | 브라우저에서 발급일 `2026-12-30`, 만료일 `2027-03-30` 확인. 갱신 중 새로고침에서 끊김이 관찰되지 않음 |

### 3.1. Nginx와 기존 Certbot 설정 확인

EC2에서 Nginx 설정을 검사하고 80번 리다이렉트를 확인했다.

~~~bash
sudo docker exec myshelf-nginx-1 nginx -t
curl -I --resolve myshelf.kr:80:127.0.0.1 http://myshelf.kr/
~~~

`curl -I`는 HEAD 요청으로 상태 코드와 응답 헤더를 확인한다. `--resolve`는 URL의 호스트 이름을 유지하면서 접속할 IP를 `127.0.0.1`로 지정한다. 이 명령으로 EC2 내부에서 Nginx의 도메인 설정을 확인할 수 있었다.

~~~bash
sudo certbot --version
sudo certbot certificates
sudo grep -E '^(authenticator|webroot_path|deploy_hook)[[:space:]]*=' \
  /etc/letsencrypt/renewal/myshelf.kr.conf
systemctl list-timers --all | grep -i certbot
sudo ls -l /etc/letsencrypt/renewal-hooks/deploy/
sudo docker exec myshelf-nginx-1 nginx -T 2>&1 \
  | grep -n -A 20 -B 3 'listen 80'
~~~

소문자 `nginx -t`는 설정을 검사하고, 대문자 `-T`는 검사와 함께 설정 내용을 출력한다. `2>&1`은 표준 오류 출력도 한데 모아 `grep`으로 넘긴다. `grep -n -A 20 -B 3`은 줄 번호와 함께 검색 결과의 뒤 20줄, 앞 3줄을 보여 준다. 출력에서 ACME 검증 경로와 일반 요청의 리다이렉트가 분리돼 있음을 확인했다.

### 3.2. Webroot 전환과 deploy hook 등록

AWS 보안 그룹에 HTTP TCP 80을 임시로 허용한 뒤 아래 명령을 실행했다. `reconfigure`는 모의 갱신이 성공하면 새 갱신 설정을 저장한다.

~~~bash
sudo certbot reconfigure --cert-name myshelf.kr \
  --webroot --webroot-path /opt/myshelf/certbot/webroot
sudo grep '^authenticator' /etc/letsencrypt/renewal/myshelf.kr.conf
~~~

훅을 만들 때 `command -v docker`로 Docker 실행 경로를 확인할 수 있다. 아래처럼 `vi`로 2절의 훅을 저장한 뒤 `cat`으로 파일 내용을 확인하고 실행 권한을 줬다.

~~~bash
sudo vi /etc/letsencrypt/renewal-hooks/deploy/reload-nginx.sh
cat /etc/letsencrypt/renewal-hooks/deploy/reload-nginx.sh
sudo chmod +x /etc/letsencrypt/renewal-hooks/deploy/reload-nginx.sh
~~~

### 3.3. 모의 갱신과 실제 갱신

~~~bash
sudo certbot renew --cert-name myshelf.kr --dry-run --run-deploy-hooks
~~~

Certbot이 표시한 `ran with error output`은 훅이 표준 오류 스트림에 메시지를 썼다는 뜻이다. 이 실행에서는 Nginx 설정 검사 성공과 reload 신호 알림이 출력됐고, Certbot은 모의 갱신 성공을 보고했다. 브라우저에서 기존 인증서로 HTTPS가 계속 열리는 것도 확인했다.

~~~bash
sudo certbot renew --cert-name myshelf.kr --force-renewal
~~~

운영 인증서 만료까지 약 76일이 남아 있어, 새 인증서가 실제로 제공되는지 시험할 때는 `--force-renewal`로 바로 갱신했다. 다음 정기 갱신에는 1절의 일반 `renew` 명령을 사용한다.

실제 반영은 브라우저가 받은 인증서의 유효기간으로 확인했다. 디스크와 제공 인증서의 SHA-256 지문 대조와 실제 타이머가 주도한 갱신은 이번 검증 기록에 포함하지 않았다.

## 참고 자료

- [Certbot 공식 문서](https://eff-certbot.readthedocs.io/en/stable/using.html)
- [Let's Encrypt 검증 방식](https://letsencrypt.org/docs/challenge-types/)
- [Nginx 프로세스 제어](https://nginx.org/en/docs/control.html)
