package br.com.tecsus.sigaubs.repositories;

import br.com.tecsus.sigaubs.entities.BasicHealthUnit;
import br.com.tecsus.sigaubs.entities.Patient;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PatientRepository extends JpaRepository<Patient, Long>, PatientRepositoryCustom {

    // A UBS do paciente é lazy e as telas de edição exibem o nome dela fora da transação.
    @Override
    @EntityGraph(attributePaths = "basicHealthUnit")
    Optional<Patient> findById(Long id);

    @EntityGraph(attributePaths = "basicHealthUnit")
    Patient findByIdAndBasicHealthUnit(Long id, BasicHealthUnit ubs);

}
