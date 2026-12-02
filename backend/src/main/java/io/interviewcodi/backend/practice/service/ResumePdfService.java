package io.interviewcodi.backend.practice.service;

import io.interviewcodi.backend.common.error.BusinessException;
import io.interviewcodi.backend.common.error.ErrorCode;
import io.interviewcodi.backend.practice.dto.PdfTextResponse;
import java.io.IOException;
import java.io.InputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;

/**
 * 이력서 PDF에서 글만 뽑는다. 설계: docs/resume-practice-design.md 5-4.
 * <ul>
 * <li>파일은 디스크에 쓰지 않는다. 요청 본문을 메모리로 읽고(최대 5MB), PDFBox도 메모리에서만 연다.</li>
 * <li>아무것도 저장하지 않고, 로그에 본문을 남기지 않는다.</li>
 * <li>2단 편집·표에서는 글 순서가 섞일 수 있어, 사용자가 확인·수정한 뒤 저장한다.</li>
 * </ul>
 */
@Service
public class ResumePdfService {

    static final int MAX_BYTES = 5 * 1024 * 1024;
    static final int MAX_PAGES = 10;
    /** 공백을 뺀 글자가 이보다 적으면 스캔 이미지 PDF로 보고 받지 않는다. */
    static final int MIN_TEXT_LENGTH = 50;

    public PdfTextResponse extractText(InputStream body) {
        byte[] pdf = readAtMost(body);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            if (document.getNumberOfPages() > MAX_PAGES) {
                throw new BusinessException(ErrorCode.PDF_TOO_LARGE);
            }
            String text = tidy(new PDFTextStripper().getText(document));
            if (text.codePoints().filter(ch -> !Character.isWhitespace(ch)).count() < MIN_TEXT_LENGTH) {
                throw new BusinessException(ErrorCode.PDF_NO_TEXT);
            }
            return new PdfTextResponse(text);
        } catch (InvalidPasswordException ex) {
            throw new BusinessException(ErrorCode.PDF_ENCRYPTED);
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.INVALID_PDF);
        }
    }

    private static byte[] readAtMost(InputStream body) {
        try {
            byte[] bytes = body.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw new BusinessException(ErrorCode.PDF_TOO_LARGE);
            }
            if (bytes.length == 0) {
                throw new BusinessException(ErrorCode.INVALID_PDF);
            }
            return bytes;
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.INVALID_PDF);
        }
    }

    /** 줄 끝 공백을 지우고, 빈 줄은 두 줄 넘게 잇지 않는다. 글 순서와 줄바꿈은 그대로 둔다. */
    static String tidy(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n')
                .replaceAll("[ \\t\\x0B\\f]+\\n", "\n")
                .replaceAll("\\n{3,}", "\n\n")
                .strip();
    }
}
