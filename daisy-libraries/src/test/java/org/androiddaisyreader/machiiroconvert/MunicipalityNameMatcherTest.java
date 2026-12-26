package org.androiddaisyreader.machiiroconvert;

import org.androiddaisyreader.machiiroconvert.model.Municipality;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MunicipalityNameMatcherTest {

    @Test
    void matchesByPrefectureAndNameIncludingBareAndGunNames() {
        List<Municipality> machiiro = Arrays.asList(
                new Municipality("1", "札幌市", "https://machiiro.town/lp/1", "北海道", "北海道札幌市"),
                new Municipality("2", "ひたちなか市", "https://machiiro.town/lp/2", "茨城県", "ひたちなか市"),
                new Municipality("3", "茨城町", "https://machiiro.town/lp/3", "茨城県", "東茨城郡茨城町"),
                new Municipality("4", "北海道", "https://machiiro.town/lp/4", "北海道", "北海道")
        );
        Set<String> keys = MunicipalityNameMatcher.buildMachiiroKeys(machiiro);

        assertTrue(MunicipalityNameMatcher.isInMachiiro("北海道", "札幌市", keys));
        assertTrue(MunicipalityNameMatcher.isInMachiiro("茨城県", "ひたちなか市", keys));
        assertTrue(MunicipalityNameMatcher.isInMachiiro("茨城県", "茨城町", keys));
        assertTrue(MunicipalityNameMatcher.isInMachiiro("北海道", "北海道", keys));

        // 都道府県が異なる同名自治体は一致させない
        assertFalse(MunicipalityNameMatcher.isInMachiiro("青森県", "札幌市", keys));
        // 区は親市と別名のため、親市が掲載されていても一致させない
        assertFalse(MunicipalityNameMatcher.isInMachiiro("北海道", "札幌市中央区", keys));
    }

    @Test
    void ignoresOrganizationNamesContainingMunicipalityName() {
        List<Municipality> machiiro = Arrays.asList(
                new Municipality("1", "恵庭市　基地・防災課", "https://machiiro.town/lp/1",
                        "北海道", "北海道恵庭市　基地・防災課")
        );
        Set<String> keys = MunicipalityNameMatcher.buildMachiiroKeys(machiiro);
        assertFalse(MunicipalityNameMatcher.isInMachiiro("北海道", "恵庭市", keys));
    }

    @Test
    void fullNameMatchingForXmlFallback() {
        Set<String> keys = MunicipalityNameMatcher.buildMachiiroKeys(Arrays.asList(
                new Municipality("1", "札幌市", "https://machiiro.town/lp/1", "北海道", "北海道札幌市"),
                new Municipality("2", "北海道", "https://machiiro.town/lp/2", "北海道", "北海道")
        ));
        assertTrue(MunicipalityNameMatcher.isFullNameInMachiiro("北海道札幌市", keys));
        assertFalse(MunicipalityNameMatcher.isFullNameInMachiiro("北海道森町", keys));
    }

    @Test
    void displayNameAndInternalUri() {
        assertEquals("北海道森町", MunicipalityNameMatcher.toDisplayName("北海道", "森町"));
        assertEquals("北海道森町", MunicipalityNameMatcher.toDisplayName("", "北海道森町"));
        assertEquals("北海道", MunicipalityNameMatcher.toDisplayName("北海道", "北海道"));
        assertEquals("mykoho://013455/269040",
                MunicipalityNameMatcher.toMyKohoUri("013455", "269040"));
    }
}
