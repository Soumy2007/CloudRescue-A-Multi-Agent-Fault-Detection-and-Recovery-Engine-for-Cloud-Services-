package com.cloudrescue.remediation;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ServiceFencingTokenRepository
        extends JpaRepository<ServiceFencingToken, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
           SELECT t
           FROM ServiceFencingToken t
           WHERE t.serviceName = :serviceName
           """)
    Optional<ServiceFencingToken> findByServiceNameForUpdate(
            @Param("serviceName") String serviceName
    );
}