import { modal, runtime, text, companyPath, request, downloadFile, showNotice, showSessionError, input } from './core.js';
import { dialogForm } from './forms.js';

export async function entityForm() {
    const path = `${companyPath()}/legal-entities`;
    const version = runtime.navigation;
    try {
        const entities = await request(path);
        if (version !== runtime.navigation || modal.open) return;
        dialogForm('Юрлица и реквизиты', `<label>Организация<select name="entityId"><option value="">Новое юрлицо</option>
            ${entities.map(entity => `<option value="${entity.id}">${text(entity.name)}</option>`).join('')}</select></label>`
            + input('Юридическое название', 'name', '', 'required maxlength="150"') + input('ИИН/БИН/ИНН', 'taxId', '', 'maxlength="24"')
            + input('Юридический адрес', 'legalAddress', '', 'maxlength="300"')
            + '<label class="wide">Банковские реквизиты<textarea rows="4" maxlength="500" name="bankDetails"></textarea></label>', 'Сохранить', async data => {
                const {entityId, ...payload} = Object.fromEntries(data);
                await request(entityId ? `${path}/${entityId}` : path, entityId ? 'PUT' : 'POST', payload);
                showNotice('Реквизиты сохранены');
            });
        const fields = modal.querySelector('form').elements;
        fields.entityId.addEventListener('change', () => {
            const entity = entities.find(entry => entry.id === Number(fields.entityId.value));
            for (const key of ['name', 'taxId', 'legalAddress', 'bankDetails']) fields.namedItem(key).value = entity?.[key] ?? '';
        });
    } catch (error) { if (!showSessionError(error)) showNotice(error.message); }
}

export async function exportPaymentsForm() {
    const path = companyPath();
    const version = runtime.navigation;
    try {
        const entities = await request(`${path}/legal-entities`);
        if (version !== runtime.navigation || modal.open) return;
        dialogForm('Выгрузить оплаты перевозчикам', '<p class="wide">Выгрузка включает закрытые рейсы с полученными документами перевозчика и выставленными документами заказчику.</p>'
            + '<div class="wide stack"><p>Оставьте выбор пустым для выгрузки по всем юрлицам.</p>'
            + entities.map(entity => `<label class="row"><input type="checkbox" name="payer" value="${entity.id}">${text(entity.name)}</label>`).join('')
            + '</div>', 'Скачать Excel', async data => {
                const file = await request(`${path}/finance-register/export`, 'POST', {payerIds: data.getAll('payer').map(Number)});
                downloadFile(file, 'Реестр оплат перевозчикам.xlsx');
            });
    } catch (error) { if (!showSessionError(error)) showNotice(error.message); }
}
