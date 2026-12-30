package kz.logisticonly.company;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class DefaultCompanyRoles {
    private final CompanyRepository data;

    DefaultCompanyRoles(CompanyRepository data) {
        this.data = data;
    }

    public void create(long companyId) {
        for (String name : List.of("Менеджер", "Руководитель", "Финансовый директор")) {
            String rights = "ORDERS_READ,ORDERS_EDIT,FINANCE";
            if (!name.equals("Менеджер")) rights += ",ORDERS_ALL,APPROVE_REPLACEMENT";
            data.insertDefaultRole(companyId, name, rights);
        }
    }
}
