package com.cshlands.perler_beads.api.common.transaction;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 事务提交之后再执行的动作，用于写 Redis 这类事务管不到的地方：在事务里写的话，事务回滚后 Redis 里的数据就错了。
 * <p>
 * 必须在事务里调用（没有事务时 registerSynchronization 会抛 IllegalStateException），没有事务的地方直接调用动作本身。
 * 事务回滚时动作不会执行。动作失败只记日志：这时数据已经提交，不能再让接口返回 500。
 */
public final class AfterCommit {
    private static final Logger log = LoggerFactory.getLogger(AfterCommit.class);

    private AfterCommit() {
    }

    /**
     * @param what   失败时写进日志的说明，例如「更新帖子 5 的热门分数」
     * @param action 要执行的动作
     */
    public static void run(String what, Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    action.run();
                } catch (RuntimeException e) {
                    log.warn("事务已提交，但{}失败", what, e);
                }
            }
        });
    }
}
