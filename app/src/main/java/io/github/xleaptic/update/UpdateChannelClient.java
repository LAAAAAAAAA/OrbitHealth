package io.github.xleaptic.update;

import java.io.File;
import java.util.function.LongConsumer;

/** Common update channel used by the public GitHub and private NAS clients. */
public interface UpdateChannelClient extends AutoCloseable {
    UpdateRelease check() throws Exception;
    File download(UpdateRelease release, LongConsumer progress) throws Exception;
    @Override void close();
}
