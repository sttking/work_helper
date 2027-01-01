package com.daquv.quviagent.runtime.loop;

import java.util.List;

import com.daquv.quviagent.adapter.AttachedNote;
import com.daquv.quviagent.adapter.event.Entry;

/**
 * workflow 이 도는 동안 사람이 더 보낸 말의 우편함. {@link ExecuteToolLoop} 가 node 경계마다 비우고, 꺼낸 말은 다음 LLM
 * 호출 전에 대화에 user 메시지로 실린다.
 *
 * <p>계약: {@link #drain()} 은 loop 스레드에서 불리고, 쌓는 쪽은 다른 스레드다. 꺼내면 비워지고 쌓인 순서를 지킨다.
 * 던지지 않아야 한다 — 새는 예외는 workflow 을 실패시킨다.
 */
@FunctionalInterface
public interface UserInbox {

    /** 쌓인 순서대로. 없으면 빈 리스트. */
    List<Word> drain();

    /**
     * @param screen      모델에게만 이 말 앞에 싣는 글. 없으면 빈 글
     * @param attachments 이 말과 함께 보낸 작업 공간의 파일
     */
    record Word(String text, String screen, List<Entry.Attached> attachments) {
        public Word {
            attachments = List.copyOf(attachments);
        }

        /** 모델이 받는 글. */
        public String toModel() {
            return screen + AttachedNote.with(text, names());
        }

        public List<String> names() {
            return attachments.stream().map(Entry.Attached::name).toList();
        }
    }
}
