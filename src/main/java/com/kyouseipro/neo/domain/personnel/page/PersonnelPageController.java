package com.kyouseipro.neo.domain.personnel.page;

import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import com.kyouseipro.neo.common.enums.code.BloodType;
import com.kyouseipro.neo.common.enums.code.CompanyCategory;
import com.kyouseipro.neo.common.enums.code.EmployeeCategory;
import com.kyouseipro.neo.common.enums.code.Gender;
import com.kyouseipro.neo.common.enums.code.PayType;
import com.kyouseipro.neo.common.enums.code.PaymentMethod;
import com.kyouseipro.neo.common.enums.code.State;
import com.kyouseipro.neo.common.enums.util.EnumUtil;
import com.kyouseipro.neo.domain.corporation.api.company.CompanyRepository;
import com.kyouseipro.neo.domain.corporation.api.office.OfficeService;
import com.kyouseipro.neo.domain.personnel.position.EmployeePositionRepository;

import lombok.RequiredArgsConstructor;

@Controller
@RequiredArgsConstructor
public class PersonnelPageController {
    private final OfficeService officeService;
    private final CompanyRepository companyRepository;
    private final EmployeePositionRepository employeePositionRepository;

    /**
	 * 従業員
	 * @param mv
	 * @return
	 */
	@GetMapping("/employee")
	@PreAuthorize("hasAnyAuthority('APPROLE_admin', 'APPROLE_master', 'APPROLE_leader', 'APPROLE_staff', 'APPROLE_user')")
	public String getEmployee() {
        return "fragments/pages/personnel/employee/content :: content";
    }

    @GetMapping("/api/employee/init/cache")
    @ResponseBody
    public Map<String, Object> initEmployee() {
        Long companyId = companyRepository.findOwnCompanyId();
        if(companyId == null){
            throw new IllegalStateException("自社会社が登録されていません。");
        }
        return Map.of(
            "common", Map.of(
                "state", EnumUtil.toMap(State.class),
                "employeeCategory", EnumUtil.toMap(EmployeeCategory.class)
            ),
            "page", Map.of(
                "companyId", companyId,
                "officeComboList", officeService.findComboByCategory(CompanyCategory.OWN.getCode()),
                "employeePositionComboList", employeePositionRepository.findCombo(),
                "genderComboList", EnumUtil.toCombo(Gender.class),
                "bloodTypeComboList", EnumUtil.toCombo(BloodType.class),
                // アルバイト給与条件の選択肢
                "payTypeComboList", EnumUtil.toCombo(PayType.class),
                "paymentMethodComboList", EnumUtil.toCombo(PaymentMethod.class)
            )
        );
    }
}