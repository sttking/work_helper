package com.daquv.quviagent.store;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.stat.internal.StatisticsImpl;
import org.hibernate.stat.spi.StatisticsFactory;
import org.hibernate.stat.spi.StatisticsImplementor;

/**
 * Hibernate's statistics for tests that count what a read costs: only what the thread that turned them on does is counted. They belong to
 * the whole program otherwise, and the heartbeat or the poll of the open streams reads a row in the middle of a measurement.
 */
public class OwnThreadStatistics implements StatisticsFactory {

    @Override
    public StatisticsImplementor buildStatistics(SessionFactoryImplementor factory) {
        return new StatisticsImpl(factory) {
            private volatile Thread counted;

            @Override
            public void setStatisticsEnabled(boolean enabled) {
                counted = enabled ? Thread.currentThread() : null;
                super.setStatisticsEnabled(enabled);
            }

            // Hibernate asks this before it counts anything.
            @Override
            public boolean isStatisticsEnabled() {
                return super.isStatisticsEnabled() && Thread.currentThread() == counted;
            }
        };
    }
}
