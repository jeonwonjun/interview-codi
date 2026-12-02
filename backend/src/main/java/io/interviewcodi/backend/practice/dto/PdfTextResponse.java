package io.interviewcodi.backend.practice.dto;

/**
 * PDF에서 뽑은 글. 저장하지 않으며, 사용자가 확인·수정한 뒤 이력서로 저장한다.
 *
 * @param text 페이지 순서대로 뽑은 글. 이력서 본문 상한(1만 자)을 넘을 수 있다. 넘으면 화면에서 줄이게 한다
 */
public record PdfTextResponse(String text) {
}
