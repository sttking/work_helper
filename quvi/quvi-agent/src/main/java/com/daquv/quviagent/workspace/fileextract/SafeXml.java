package com.daquv.quviagent.workspace.fileextract;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.SAXParserFactory;

/**
 * 외부 엔티티·DTD 를 끈 XML 파서 팩토리.
 *
 * <p>오늘 여기를 지나는 경로는 xlsx 시트 XML 을 읽는 {@code XlsxSheets} 와 hwpx 본문을 읽는 {@link HwpxTextExtractor}, xlsx 에
 * 행·열을 넣는 {@code WorkbookInserts} 다. docx·pptx 추출,
 * 양식 채우기, xlsx shared strings 는 POI 자기 파서가 읽어 여기를 지나지 않는다. 사용자가 올린 파일을
 * 파서를 직접 만들어 읽는 경로가 새로 생기면 여기를 지나야 한다 — 직접 {@code newInstance()} 를 부르면
 * JDK 기본값이 그대로 나오고, 그 기본값은 DOCTYPE 과 SYSTEM 엔티티를 받는다. 즉 업로드 한 건으로
 * 컨테이너의 로컬 파일이 추출 텍스트에 실려 나간다.
 *
 * <p>여기서 끄는 것과 POI 가 자기 내부 파서에 거는 것은 별개다. POI 는 오늘 같은 설정을 걸지만
 * 그건 상류 구현의 선택이지 우리 계약이 아니다 — 그래서 테스트가 <b>추출 결과</b>를 두고 잠근다.
 */
public final class SafeXml {

    private static final String DISALLOW_DOCTYPE = "http://apache.org/xml/features/disallow-doctype-decl";
    private static final String EXTERNAL_GENERAL = "http://xml.org/sax/features/external-general-entities";
    private static final String EXTERNAL_PARAMETER = "http://xml.org/sax/features/external-parameter-entities";
    private static final String LOAD_EXTERNAL_DTD = "http://apache.org/xml/features/nonvalidating/load-external-dtd";

    private SafeXml() {
    }

    public static SAXParserFactory saxParserFactory() {
        SAXParserFactory f = SAXParserFactory.newInstance();
        try {
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature(DISALLOW_DOCTYPE, true);
            f.setFeature(EXTERNAL_GENERAL, false);
            f.setFeature(EXTERNAL_PARAMETER, false);
            f.setFeature(LOAD_EXTERNAL_DTD, false);
        } catch (Exception e) {
            // 하나라도 못 걸면 하드닝이 반쪽이라 진행하지 않는다 — 조용히 열린 파서를 돌려주는 것보다 낫다.
            throw new IllegalStateException("XML 파서 하드닝 실패", e);
        }
        f.setXIncludeAware(false);
        f.setNamespaceAware(true);
        return f;
    }

    public static DocumentBuilderFactory documentBuilderFactory() {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        try {
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature(DISALLOW_DOCTYPE, true);
            f.setFeature(EXTERNAL_GENERAL, false);
            f.setFeature(EXTERNAL_PARAMETER, false);
            f.setFeature(LOAD_EXTERNAL_DTD, false);
        } catch (Exception e) {
            throw new IllegalStateException("XML 파서 하드닝 실패", e);
        }
        f.setXIncludeAware(false);
        f.setExpandEntityReferences(false);
        f.setNamespaceAware(true);
        return f;
    }
}
