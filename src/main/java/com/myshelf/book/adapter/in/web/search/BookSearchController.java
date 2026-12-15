package com.myshelf.book.adapter.in.web.search;

import com.myshelf.auth.adapter.in.security.JwtUserIdResolver;
import com.myshelf.book.application.dto.ExternalBookSearchResult;
import com.myshelf.book.application.port.in.search.ExternalBookSearchUseCase;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.constraints.NotBlank;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@RequestMapping("/api/books/search")
public class BookSearchController {
  private final ExternalBookSearchUseCase externalBookSearchUseCase;

  // 최초 도서 검색
  @GetMapping
  public ResponseEntity<ExternalBookSearchResponse> search(
      @AuthenticationPrincipal Jwt jwt, @RequestParam @NotBlank String keyword) {
    UUID userId = JwtUserIdResolver.resolveUserId(jwt);
    ExternalBookSearchResult searchResult =
        externalBookSearchUseCase.search(userId, keyword.strip());
    return ResponseEntity.ok(ExternalBookSearchResponse.from(searchResult));
  }

  // '더보기' 도서 검색
  @GetMapping("/{searchId}")
  public ResponseEntity<ExternalBookSearchResponse> loadMore(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID searchId) {
    UUID userId = JwtUserIdResolver.resolveUserId(jwt);
    ExternalBookSearchResult searchResult = externalBookSearchUseCase.loadMore(userId, searchId);
    return ResponseEntity.ok(ExternalBookSearchResponse.from(searchResult));
  }
}
