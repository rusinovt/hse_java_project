package kz.logisticonly.directory;

import java.util.List;
import kz.logisticonly.common.ApiException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.*;

@Service
public class Directory {
    private static final String COLUMNS = "id, kind, legal_name, tax_id, phone";
    private final DirectoryRepository data;

    Directory(DirectoryRepository data) { this.data = data; }

    public List<DirectoryApi.Counterparty> list(long companyId, DirectoryApi.Kind kind) {
        if (kind == null) return data.listAll(companyId);
        return data.listByKind(companyId, kind.name());
    }

    public DirectoryApi.Counterparty find(long companyId, long id, DirectoryApi.Kind kind) {
        return data.findCounterparty(companyId, id, kind.name())
                        .orElseThrow(ApiException::missing);
    }

    // Сохраняем карточку заказчика или перевозчика в справочнике компании.
    public void save(long companyId, Long id, DirectoryApi.Input input) {
        String phone = input.phone() == null ? "" : input.phone().strip();
        try {
            if (id == null) {
                data.insertCounterparty(companyId, input.kind().name(), input.legalName().strip(), input.taxId(), phone);
            } else {
                find(companyId, id, input.kind());
                data.updateCounterparty(input.legalName().strip(), input.taxId(), phone, companyId, id);
            }
        } catch (DuplicateKeyException duplicate) {
            throw ApiException.conflict("Контрагент с таким ИИН, БИН или ИНН уже есть");
        }
    }
}
