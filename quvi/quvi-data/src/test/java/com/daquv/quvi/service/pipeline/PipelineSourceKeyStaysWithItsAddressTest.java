package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.HttpSource;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.KeyPlacement;
import com.daquv.quvi.dto.pipeline.PipelinePreviewRequest;
import com.daquv.quvi.dto.pipeline.PipelineSaveRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.PipelineRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a stored source key goes only to the address (scheme, host, port) it was stored for: a preview or a save
 * whose definition calls another address with the key left empty is refused and asks for the key again, as a DB
 * Source asks for its password again when its target changes; another path on the same address keeps the stored key.
 * A key sent in the address marks its place after the host only: a save marking it in the host, in a parameter, or
 * with no place marked is refused.
 *
 * Rule: DP-I9
 */
class PipelineSourceKeyStaysWithItsAddressTest extends PipelineServiceTestBase {

    @Autowired PipelineRepository pipelines;

    @Test
    void aPreviewOfAnotherAddressDoesNotTakeTheStoredKey() {
        String admin = systemAdmin();
        actAs(admin);
        Long id = service.save(admin, null, keyed("https://api.example.com/items", "k1")).id();

        assertThatThrownBy(() -> service.preview(admin,
                new PipelinePreviewRequest(id, null, keyed("https://collector.example.net/items", null))))
                .isInstanceOf(BusinessException.class).hasMessage(SourceKeyDestination.RETYPE_KEY);
        assertThatThrownBy(() -> service.preview(admin,
                new PipelinePreviewRequest(id, null, keyed("https://api.example.com:8443/items", ""))))
                .isInstanceOf(BusinessException.class).hasMessage(SourceKeyDestination.RETYPE_KEY);
    }

    @Test
    void aSaveToAnotherAddressAsksForTheKeyAndAnotherPathKeepsIt() {
        String admin = systemAdmin();
        actAs(admin);
        Long id = service.save(admin, null, keyed("https://api.example.com/items", "k1")).id();

        assertThatThrownBy(() -> service.save(admin, id, keyed("https://collector.example.net/items", null)))
                .isInstanceOf(BusinessException.class).hasMessage(SourceKeyDestination.RETYPE_KEY);
        assertThat(pipelines.findById(id).orElseThrow().openSourceKey()).isEqualTo("k1");

        service.save(admin, id, keyed("https://API.example.com:443/v2/items", null));
        assertThat(pipelines.findById(id).orElseThrow().openSourceKey()).isEqualTo("k1");

        service.save(admin, id, keyed("https://collector.example.net/items", "k2"));
        assertThat(pipelines.findById(id).orElseThrow().openSourceKey()).isEqualTo("k2");
    }

    @Test
    void aKeyInTheAddressHasItsPlaceAfterTheHostOnly() {
        String admin = systemAdmin();
        actAs(admin);

        Long id = service.save(admin, null, keyed("https://api.example.com/${key}/json/items", "k1",
                KeyPlacement.PATH)).id();
        assertThat(pipelines.findById(id).orElseThrow().openSourceKey()).isEqualTo("k1");

        assertThatThrownBy(() -> service.save(admin, null, keyed("https://${key}.example.com/json", "k1",
                KeyPlacement.PATH))).hasMessageContaining(HttpSourceFetcher.KEY_MARK);
        assertThatThrownBy(() -> service.save(admin, null, keyed("https://api.example.com/json", "k1",
                KeyPlacement.PATH))).hasMessageContaining(HttpSourceFetcher.KEY_MARK);
        assertThatThrownBy(() -> service.save(admin, null, keyed("https://api.example.com/${key}/json", "k1",
                KeyPlacement.QUERY))).hasMessageContaining(HttpSourceFetcher.KEY_MARK);
    }

    @Test
    void theAddressIsTheSchemeHostAndPortTheCallReaches() {
        assertThat(SourceKeyDestination.origin("https://user@API.Example.com:443/v1?x=${cursor}"))
                .isEqualTo("https://api.example.com");
        assertThat(SourceKeyDestination.origin("https://api.example.com@collector.example.net/v1"))
                .isEqualTo("https://collector.example.net");
        assertThat(SourceKeyDestination.origin("http://api.example.com:80/")).isEqualTo("http://api.example.com");
        assertThat(SourceKeyDestination.origin("http://api.example.com/")).isNotEqualTo("https://api.example.com");
    }

    private PipelineSaveRequest keyed(String url, String key) {
        return keyed(url, key, KeyPlacement.QUERY);
    }

    private PipelineSaveRequest keyed(String url, String key, KeyPlacement keyIn) {
        PipelineSaveRequest base = definition("rates", url, null);
        HttpSource h = base.definition().http();
        HttpSource withKey = new HttpSource(h.method(), h.url(), h.query(), h.headers(), h.body(), keyIn,
                keyIn == KeyPlacement.PATH ? null : "serviceKey", null, h.recordsPath(), h.paging(), h.minIntervalMs());
        return new PipelineSaveRequest(base.name(), base.sourceKind(), base.targetDbSourceId(), base.targetSchema(),
                base.scheduleCron(), base.enabled(), new PipelineDefinition(withKey, null, base.definition().streams()),
                key, null, null, null, null);
    }
}
