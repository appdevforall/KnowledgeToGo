package org.appdevforall.k2go.rootfs.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

/** An edition can be selected only when the mirror answers its pointer with a plausible size. */
public class GetMirrorEditionsUseCaseTest {

    private static final long GOOD = 1_487_371_808L;

    private static RootfsRepository mirror(Map<RootfsTier, Long> sizes) {
        return new RootfsRepository() {
            @Override
            public Rootfs fetchLive(RootfsTier tier, RootfsAbi abi) {
                Long b = sizes.get(tier);
                long bytes = b == null ? -1 : b;
                return new Rootfs(tier, abi, "http://m/" + tier.id(), bytes, bytes > 0);
            }

            @Override
            public Rootfs fallback(RootfsTier tier, RootfsAbi abi) {
                return new Rootfs(tier, abi, "http://m/" + tier.id(), GOOD, false);
            }
        };
    }

    @Test
    public void onlyTheEditionsOnTheMirror() {
        Map<RootfsTier, Long> sizes = new HashMap<>();
        sizes.put(RootfsTier.BASIC, GOOD);
        sizes.put(RootfsTier.FULL, 3_952_063_975L);
        assertEquals(EnumSet.of(RootfsTier.BASIC, RootfsTier.FULL),
                new GetMirrorEditionsUseCase(mirror(sizes)).execute(RootfsAbi.ARM64_V8A));
    }

    @Test
    public void aMirrorThatDoesNotAnswerHasNone() {
        assertTrue(new GetMirrorEditionsUseCase(mirror(new HashMap<>())).execute(RootfsAbi.ARMEABI_V7A).isEmpty());
    }

    @Test
    public void anImplausibleSizeDoesNotCount() {
        Map<RootfsTier, Long> sizes = new HashMap<>();
        sizes.put(RootfsTier.BASIC, 1234L);
        sizes.put(RootfsTier.STANDARD, GOOD);
        assertEquals(EnumSet.of(RootfsTier.STANDARD),
                new GetMirrorEditionsUseCase(mirror(sizes)).execute(RootfsAbi.ARM64_V8A));
    }
}
