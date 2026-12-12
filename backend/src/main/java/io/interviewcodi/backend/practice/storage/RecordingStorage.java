package io.interviewcodi.backend.practice.storage;

import org.springframework.core.io.Resource;

/**
 * 녹음 파일 저장소. 지금은 로컬 디스크, 배포할 때 S3 호환 저장소로 바꾼다(설계 문서 5-3).
 * 키는 서버가 만들고 외부에 공개하지 않는다. 파일 접근 권한 확인은 호출하는 쪽(API)이 한다.
 */
public interface RecordingStorage {

    void save(String key, byte[] content);

    Resource load(String key);

    /**
     * 파일을 실제로 지운다. 없는 파일이면 아무것도 하지 않는다.
     * DB에 기록되지 못한 파일(저장 뒤 트랜잭션 실패)과 보관 기간이 지난 녹음을 파기할 때 쓴다.
     * 사용자가 녹음을 지우면 먼저 행에 삭제 시각만 찍는다(결정 기록 0011).
     */
    void delete(String key);
}
