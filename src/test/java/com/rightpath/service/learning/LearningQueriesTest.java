package com.rightpath.service.learning;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.List;
import java.util.Map;

import org.hibernate.dialect.MySQLDialect;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

import com.rightpath.repository.UsersRepository;
import com.rightpath.repository.learning.LearningCodingAttemptRepository;
import com.rightpath.repository.learning.LearningEntitlementRepository;
import com.rightpath.repository.learning.LearningPlanRepository;
import com.rightpath.repository.learning.LearningTopicRepository;
import com.rightpath.repository.learning.LearningTopicTestRepository;
import com.rightpath.repository.learning.LearningUpdateRepository;
import com.rightpath.repository.learning.PracticeActivityRepository;

/** A query with a mistake stops the app from starting, so each one is checked against the entities. Needs no database. */
class LearningQueriesTest {

    @Test
    void everyQueryMatchesTheEntities() {
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setPackagesToScan("com.rightpath.entity");
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.dialect", MySQLDialect.class.getName(),
                "hibernate.boot.allow_jdbc_metadata_access", "false", "hibernate.hbm2ddl.auto", "none",
                "hibernate.physical_naming_strategy",
                "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();
        try (var em = factory.getObject().createEntityManager()) {
            JpaRepositoryFactory repositories = new JpaRepositoryFactory(em);
            for (Class<?> r : List.of(UsersRepository.class, LearningPlanRepository.class,
                    LearningTopicRepository.class, LearningTopicTestRepository.class,
                    LearningCodingAttemptRepository.class, LearningUpdateRepository.class,
                    LearningEntitlementRepository.class, PracticeActivityRepository.class)) {
                assertNotNull(repositories.getRepository(r));
            }
        } finally {
            factory.destroy();
        }
    }
}
