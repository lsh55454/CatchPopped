# CatchPopped 구현 명세

2026-11-30 기준. ✅ 완료 · 🔶 일부 · ⬜ 예정

## 1. 흐름

```
즉시 실행 → 녹음(WAV) → 디노이즈 → 무음 분할 → STT → LLM 문서 → 목록
```

| 패키지 | 역할 |
|---|---|
| `recording` | `WavRecorder`: 16kHz mono PCM16 WAV |
| `audio` | `Denoiser`, `Chunker`(무음 분할), `WavFile` |
| `stt` | `FileTranscriber`(시스템 인식기), `WhisperTranscriber`(whisper.cpp), `SpeechTranscriber`(실시간) |
| `llm` | `GemmaSummarizer`, `Prompts`, `ModelOutput`(출력 정리) |
| `pipeline` | `IdeaProcessor`(처리 순서), `ProcessingService`(백그라운드 유지) |
| `data` / `settings` / `models` | JSON 저장소, 설정, 모델 파일 가져오기 |
| `quick` | 빠른 설정 타일 |

## 2. 결정 사항

| 항목 | 내용 | |
|---|---|---|
| 기기 | Galaxy S21, Android 15. minSdk 30, 파일 STT는 API 33+ | ✅ |
| 저장 | 원본 `raw.wav` 항상 보존, 디노이즈는 `clean.wav`. 데이터는 `files/ideas.json` | ✅ |
| 모델 | APK 미포함. 설정에서 가져오기 → `files/models/` | ✅ |
| 처리 | 앱 전역 코루틴 + foreground service(dataSync) + wake lock | ✅ |
| 오프라인 | `INTERNET` 권한 없음 | ✅ |
| ABI | `arm64-v8a`만 | ✅ |
| 언어 | 앱 문구 한국어 고정 | ⬜ 다국어 |

## 3. 디노이즈

- 100Hz 고역통과(2차 Butterworth) + 피크 정규화. 노이즈 게이트 없음
- 설정에서 on/off, 상세 화면에서 원본·디노이즈 각각 다시 받아쓰기
- ⬜ 원본 vs 디노이즈 정확도 비교 (실외 소음 포함)

## 4. STT

- 무음 분할(`Chunker`): 0.8초 이상 무음에서 자르고 양끝 0.2초만 남김. 20초 초과 조각은 가장 조용한 곳에서 자름
- 시스템 인식기: 조각마다 세션, 온디바이스 우선. `ko-KR` 고정이라 영어 발화 인식 안 됨
- Whisper: `ggml-large-v3-turbo-q5_0.bin`, 조각을 28초 창으로 묶어 입력. 녹음 길이의 약 3배 소요. small은 시스템 인식기보다 부정확해 제외
- 전사본 옆에 엔진·입력·소요시간 표시
- ⬜ 엔진 × 디노이즈 정확도(CER) 측정

## 5. LLM

- Gemma 3 1B int4 (`Gemma3-1B-IT_multi-prefill-seq_q4_ekv2048.task`, 555MB), MediaPipe `tasks-genai` 0.10.35, GPU 고정
- 받아쓰기 후 자동 생성(설정에서 모델 선택 시). 상세 화면에서 다시 만들기·편집
- 전체 합치기: 짧은 메모들을 날짜순으로 이어 한 문서로. 2048토큰 한도에서 최근 메모부터
- 양식: 제목 / 한 줄 요약 / 배경 / 아이디어 / 실행 방법 / 기대 효과 / 다음 할 일 / 검토 포인트
- Gemma 대화 템플릿 직접 부착, 출력의 `\n`·코드블록 정리 후 Markdown 표시
- MediaPipe LLM은 유지보수 전용(공식) → ⬜ LiteRT-LM 전환(4096토큰). Kotlin 상향 필요할 수 있음
- NPU: S21 칩 미지원

## 6. 화면

| 화면 | 구성 |
|---|---|
| 목록 | 제목·날짜, 녹음 버튼. ⋯: 전체를 한 문서로, 설정 |
| 녹음 | 타이머, 레벨, 취소/저장 |
| 상세 | 문서/전사본 탭(하단). ⋯: 편집, 문서 다시 만들기, 재생, 다시 받아쓰기, 프롬프트 복사, 삭제 |
| 설정 | 녹음 방식, 빅스비로 열면 바로 녹음, 디노이즈·엔진(파일 모드), 문서 생성 모델, 마지막 실행 경로 |

## 7. 즉시 실행 🔶

| 경로 | 방식 |
|---|---|
| 아이콘 길게 누르기 → 녹음 | App Shortcut ✅ 기기 확인 |
| 빠른 설정 타일 | `RecordTileService` ✅ 기기 확인 |
| "빅스비, CatchPopped 열어줘" | 연 앱의 패키지(`getReferrer`)가 `com.samsung.android.bixby…`면 녹음. 아이콘으로 열면 목록. 패키지명은 추정, 설정의 "마지막 실행 경로"로 확인 중 |
| 딥링크 `catchpopped://record` | 루틴 등 (빠른 명령어 지원 미확인) |

Bixby 캡슐은 만들지 않음. 2026년 현재 Bixby는 음성 비서만 남았고 개발자 문서는 2023년 이후 갱신이 거의 없음.

## 8. 빌드

- AGP 9.4.1, Gradle 9.6.0, Kotlin 2.2.10, compileSdk 37
- NDK 30.0.16248370, CMake 4.1.2. whisper.cpp는 submodule (`git submodule update --init --depth 1`)
- whisper.cpp는 디버그 빌드에서도 -O3, `armv8.2-a+dotprod+fp16`. 첫 빌드 수 분

## 9. 해결한 문제

| 증상 | 원인 | 조치 |
|---|---|---|
| 받아쓰기 오류 코드 2 | 기본 인식기가 네트워크 필요 | 온디바이스 인식기 우선 |
| 긴 침묵 뒤 끊김 | 인식기가 침묵에서 세션 종료 | 무음 분할, 조각마다 세션 |
| 오류 코드 11 | 조각마다 인식기 생성·파괴 (추정) | 인식기 재사용, 재시도 |
| Whisper 느림 | 짧은 조각도 30초 창 계산 | 28초 창으로 묶음 |
| 문서에 `\n` 노출 | 모델이 줄바꿈을 글자로 출력 | 출력 정리 |
| 메모가 짧아 문서 재료 부족 | 실제 사용 패턴 | 전체 합치기 |

## 10. 남은 일 (기능 동결 12/14, 발표 12/21·23)

- ⬜ 즉시 실행 기기 확인
- ⬜ 화면 꺼진 상태 녹음 (마이크 foreground service)
- ⬜ 정확도·시간 측정 (보고서용)
- ⬜ LiteRT-LM 전환
- ⬜ PDF·공유
- ⬜ 선택 합치기 또는 자동 묶기
