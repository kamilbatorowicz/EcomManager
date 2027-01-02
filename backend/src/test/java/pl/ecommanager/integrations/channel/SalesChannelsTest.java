package pl.ecommanager.integrations.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import pl.ecommanager.catalog.model.Platform;

class SalesChannelsTest {
    private static SalesChannel channel(Platform platform) {
        SalesChannel channel = mock(SalesChannel.class);
        when(channel.platform()).thenReturn(platform);
        return channel;
    }

    @Test
    void picksChannelByPlatform() {
        SalesChannel allegro = channel(Platform.ALLEGRO);
        SalesChannel other = channel(Platform.ALLEGRO_SIMULATED);
        var channels = new SalesChannels(List.of(allegro, other));

        assertThat(channels.get(Platform.ALLEGRO_SIMULATED)).isSameAs(other);
        assertThat(channels.get(Platform.ALLEGRO)).isSameAs(allegro);
        assertThat(channels.all()).containsExactly(allegro, other);
    }

    @Test
    void failsForPlatformWithoutChannel() {
        var channels = new SalesChannels(List.of(channel(Platform.ALLEGRO)));

        assertThatThrownBy(() -> channels.get(Platform.ALLEGRO_SIMULATED))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ALLEGRO_SIMULATED");
    }
}
