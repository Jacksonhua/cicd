package com.local.cicd.build;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.local.cicd.pipeline.BuildPipeline;
import com.local.cicd.support.TestProperties;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** dispatch 关闭时不得改任何构建状态，也不得消费队列。 */
class BuildDispatcherDisabledTest {

    private BuildDispatcher dispatcher(BuildService buildService) {
        return new BuildDispatcher(TestProperties.at(Path.of("/tmp")),
            mock(BuildRepository.class), buildService, mock(BuildPipeline.class), false);
    }

    @Test
    void startupDoesNotRecoverWhenDispatchIsDisabled() {
        BuildService buildService = mock(BuildService.class);
        dispatcher(buildService).onStartup();

        verify(buildService, never()).recover();
    }

    @Test
    void enqueueDoesNotTouchTheDatabaseWhenDispatchIsDisabled() {
        BuildRepository builds = mock(BuildRepository.class);
        BuildDispatcher dispatcher = new BuildDispatcher(TestProperties.at(Path.of("/tmp")),
            builds, mock(BuildService.class), mock(BuildPipeline.class), false);

        dispatcher.enqueue(42L);

        verifyNoInteractions(builds);
    }
}
