package mobile.nimbus.assistant.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.beans.factory.ObjectProvider;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Two instances of the service that load the documents at the same time: each has its own PolicyIndex, both one database. */
@Testcontainers
class IngestionOnPostgresTest {

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg17").asCompatibleSubstituteFor("postgres"));

    @SuppressWarnings("unchecked")
    static PolicyIndex instance(VectorStore store) {
        var database = new PGSimpleDataSource();
        database.setUrl(postgres.getJdbcUrl());
        database.setUser(postgres.getUsername());
        database.setPassword(postgres.getPassword());
        var index = new PolicyIndex(store, mock(ObjectProvider.class), "../docs/policies", 0.25, 8, 60);
        index.setDatabase(database, "pgvector");
        return index;
    }

    @Test
    void whileOneInstanceLoadsTheOtherIsToldSoAndDeletesNothing() throws Exception {
        VectorStore first = mock(VectorStore.class);
        VectorStore second = mock(VectorStore.class);
        var storing = new CountDownLatch(1);
        var mayFinish = new CountDownLatch(1);
        doAnswer(call -> {
            storing.countDown();
            mayFinish.await(10, TimeUnit.SECONDS);
            return null;
        }).when(first).add(anyList());
        var one = new Thread(instance(first)::ingest);
        one.start();
        assertThat(storing.await(20, TimeUnit.SECONDS)).isTrue();

        PolicyIndex other = instance(second);
        assertThatThrownBy(other::ingest).isInstanceOf(PolicyIndex.IngestionRunning.class);
        verify(second, never()).delete(any(Filter.Expression.class));

        mayFinish.countDown();
        one.join(10_000);
        assertThat(other.ingest().stored()).isPositive();
    }
}
