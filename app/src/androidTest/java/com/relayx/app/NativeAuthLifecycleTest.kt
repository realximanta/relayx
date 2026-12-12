package com.relayx.app

import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class NativeAuthLifecycleTest {
    @Test fun uninitializedNativeClientCanBeCancelledWithoutCredentials() {
        Client.execute(TdApi.SetLogVerbosityLevel(0))
        Client.execute(TdApi.SetLogStream(TdApi.LogStreamEmpty()))
        val waiting = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val client = Client.create({ update ->
            if (update is TdApi.UpdateAuthorizationState) {
                when (update.authorizationState) {
                    is TdApi.AuthorizationStateWaitTdlibParameters -> waiting.countDown()
                    is TdApi.AuthorizationStateClosed -> closed.countDown()
                }
            }
        }, null, null)
        try {
            assertTrue(waiting.await(15, TimeUnit.SECONDS))
        } finally {
            client.send(TdApi.Destroy(), null)
        }
        assertTrue(closed.await(30, TimeUnit.SECONDS))
    }
}
