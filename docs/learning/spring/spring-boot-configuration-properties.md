# Spring Boot 설정 바인딩 선언과 Bean 등록

## 1. 어노테이션의 역할

`@ConfigurationProperties`로 **바인딩 규칙을 선언**하고, 아래 두 방식 중 하나로 **Spring Boot가 그 규칙을 적용해 설정 Bean을 생성·등록하도록 한다.**

| 구분 | 어노테이션 | 역할 |
|---|---|---|
| 규칙 선언 | `@ConfigurationProperties` | 어떤 접두사의 설정값을 이 타입에 바인딩할지 선언 |
| 규칙 적용 및 Bean 등록 — 직접 지정 | `@EnableConfigurationProperties` | 지정한 타입의 바인딩 규칙을 적용해 설정 Bean을 생성·등록하도록 함 |
| 규칙 적용 및 Bean 등록 — 자동 탐색 | `@ConfigurationPropertiesScan` | 탐색 범위에서 선언된 타입을 찾아 바인딩 규칙을 적용하고 설정 Bean을 생성·등록하도록 함 |

두 등록 방식을 함께 쓸 필요는 없다. **규칙 선언만으로 설정값이 들어가는 것은 아니다. 실제 바인딩은 Spring Boot가 설정 Bean을 생성하는 과정에서 수행한다.**

## 2. MyShelf의 적용 예

```java
package com.myshelf.auth.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "auth.session")
public record AuthSessionProperties(Duration expiration) {}
```

```java
package com.myshelf.auth.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(AuthSessionProperties.class)
public class AuthSessionConfig {}
```

`AuthSessionProperties`는 `auth.session` 아래 값을 연결한다는 규칙을 선언한다. `AuthSessionConfig`는 이 타입을 처리 대상으로 등록한다. Spring Boot는 선언된 규칙에 따라 `auth.session.expiration: 7d`를 `Duration`으로 변환하고, record 생성자에 전달해 Bean을 생성한다. 이 Bean을 `AuthService`에 주입한다.

## 3. 등록 전 IDE에서 진단이 표시된 이유

`Not registered via @EnableConfigurationProperties, marked as Spring component, or scanned via @ConfigurationPropertiesScan`

이 메시지는 바인딩 규칙은 있지만 Spring이 해당 타입을 설정 Bean으로 등록할 경로를 찾지 못했다는 뜻이다. `@ConfigurationProperties` 자체는 Bean을 등록하지 않는다. 위 설정 클래스를 추가하면 등록 경로가 생겨 진단이 사라진다. 등록 누락만으로 record 선언이 Java 컴파일 오류가 되는 것은 아니다.

## 참고 자료

- [Spring Boot — Externalized Configuration](https://docs.spring.io/spring-boot/reference/features/external-config.html)
