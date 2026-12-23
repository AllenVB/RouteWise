package com.routewise.transfer;

import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DepotTransferRepository extends JpaRepository<DepotTransfer, Long> {

    List<DepotTransfer> findAllByOrderByTransferredAtDescIdDesc(Pageable page);
}
