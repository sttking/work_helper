package com.daquv.quvi.entity.converter;

import com.daquv.quvi.entity.NodeType;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * {@code quvi_node_config.node_type} — 저장 문자열은 enum 이름 그대로다({@code EnumType.STRING} 과 같다).
 *
 * <p>계약: 코드가 정의하지 않는 이름은 {@code null} 로 읽는다. 배포의 행은 코드가 그 node 를 걷은 뒤에도 남는다 —
 * Liquibase 이력 없이 깔린 설치, DBA 가 손으로 적용한 SQL, 정리 이후에 옛 instance 가 쓴 행. 던지면 그 행을 든
 * 조회 전부가 터지고, 기동이 그 조회를 지나므로 재배포가 선다. null 행은 저장소가 걸러서 호출자에게 닿지 않는다.
 */
@Converter
public class NodeTypeConverter implements AttributeConverter<NodeType, String> {

    @Override
    public String convertToDatabaseColumn(NodeType attribute) {
        return attribute == null ? null : attribute.name();
    }

    @Override
    public NodeType convertToEntityAttribute(String dbData) {
        return NodeType.byStoredName(dbData);
    }
}
