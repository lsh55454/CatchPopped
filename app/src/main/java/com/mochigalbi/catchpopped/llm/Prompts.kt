package com.mochigalbi.catchpopped.llm

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Prompts {

    private val FORMAT = """
        핵심 용어는 영어를 함께 적어라.
        Markdown 문서 본문만 출력하라. 코드 블록(```)이나 따옴표로 감싸지 말고, 각 항목은 "- "로 시작하라.

        # 제목
        ## 한 줄 요약
        ## 배경 / 문제
        ## 아이디어
        ## 실행 방법
        ## 기대 효과
        ## 다음 할 일
        ## 검토 포인트
    """.trimIndent()

    private val DOCUMENT_INSTRUCTIONS = """
        다음은 사용자가 말로 녹음한 아이디어의 전사본이다.
        전사본에 있는 내용만 사용해서 아래 양식의 한국어 문서로 정리하라.
        전사본에 없는 내용은 추가하지 말고, 추측은 "검토 포인트"에만 적어라.
    """.trimIndent()

    private val MERGE_INSTRUCTIONS = """
        다음은 사용자가 여러 번에 걸쳐 말로 녹음한 짧은 아이디어 메모들이다. 오래된 것부터 적었다.
        메모에 있는 내용만 사용해서, 관련된 메모끼리 묶어 아래 양식의 한국어 문서 하나로 정리하라.
        서로 관련 없는 메모는 "아이디어" 아래 별도 항목으로 나눠 적어라.
        메모에 없는 내용은 추가하지 말고, 추측과 메모 사이의 모순은 "검토 포인트"에만 적어라.
    """.trimIndent()

    /** Full prompt for turning a transcript into the one-page document. */
    fun document(transcript: String): String =
        DOCUMENT_INSTRUCTIONS + "\n" + FORMAT + "\n\n전사본:\n" + transcript.trim()

    /** Full prompt for turning several notes into one document. */
    fun merge(notes: List<Note>): String =
        MERGE_INSTRUCTIONS + "\n" + FORMAT + "\n\n메모:\n" + notesText(notes)

    /** Notes oldest first, each under its date. Also stored as the merged idea's transcript. */
    fun notesText(notes: List<Note>): String {
        val formatter = SimpleDateFormat("M월 d일 HH:mm", Locale.KOREAN)
        return notes.sortedBy { it.createdAt }.joinToString("\n\n") { note ->
            "[" + formatter.format(Date(note.createdAt)) + "]\n" + note.text.trim()
        }
    }
}
