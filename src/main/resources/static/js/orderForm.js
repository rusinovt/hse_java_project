import { modal, selectedCompany, companyPath, request, showNotice, input } from './core.js';
import { page } from './navigation.js';
import { rateText } from './rates.js';
import { dialogForm, amountFields, payloadForAmount, isoDate, dateInput, directoryField, linkCounterparty } from './forms.js';

export function orderForm(order, entries) {
    const path = `${companyPath()}/orders${order ? `/${order.id}` : ''}`;
    const rules = 'required maxlength="150"';
    const finance = selectedCompany().permissions.includes('FINANCE');
    const locked = Boolean(order?.documentsIssued);
    dialogForm(order ? 'Изменить заказ' : 'Новый заказ',
        directoryField('Клиент', 'client', order?.client, order?.clientId, entries) + input('Груз', 'cargo', order?.cargo, 'required maxlength="250"')
        + input('Откуда', 'origin', order?.origin, rules) + input('Куда', 'destination', order?.destination, rules)
        + dateInput('Дата погрузки', 'loadDate', order?.loadDate)
        + dateInput('Дата выгрузки', 'deliveryDate', order?.deliveryDate)
        + (locked ? '' : `<label>Тип перевозки<select name="domestic" required>
            <option value="">Выберите тип</option><option value="true" ${order?.domestic === true ? 'selected' : ''}>Внутренняя</option>
            <option value="false" ${order?.domestic === false ? 'selected' : ''}>Международная</option></select></label>`)
        + (finance && !locked ? input('НДС, %', 'vatPercent', rateText(order?.vatPercent), 'inputmode="decimal" maxlength="8" pattern="[0-9]{1,3}([,.][0-9]{1,4})?"') : '')
        + (finance && !locked ? amountFields('Ставка клиента', 'income', order?.finance?.income, order?.finance?.currency, order?.finance?.vatIncluded) : ''),
        'Сохранить заказ', async data => {
            const payload = payloadForAmount(data, 'income');
            if (data.has('domestic')) payload.domestic = data.get('domestic') === 'true';
            if (data.has('vatPercent')) payload.vatPercent = payload.domestic ? data.get('vatPercent').replace(',', '.') : '0';
            linkCounterparty(payload, 'client', entries);
            for (const name of ['loadDate', 'deliveryDate']) payload[name] = isoDate(payload[name]);
            if (payload.deliveryDate < payload.loadDate) {
                throw new Error('Дата выгрузки раньше даты погрузки');
            }
            const result = await request(path, order ? 'PUT' : 'POST', payload);
            await page('detail', result.order.id);
            showNotice('Заказ сохранён');
        });
    const type = modal.querySelector('[name=domestic]');
    const vat = modal.querySelector('[name=vatPercent]');
    if (vat) {
        const sync = () => {
            vat.closest('label').hidden = type.value !== 'true';
            vat.required = type.value === 'true';
            vat.disabled = type.value !== 'true';
        };
        type.addEventListener('change', sync);
        sync();
    }
}
