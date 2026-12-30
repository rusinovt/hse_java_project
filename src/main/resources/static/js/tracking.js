import { modal, runtime, text, date, companyPath, request, showNotice, showSessionError, input, actionButton } from './core.js';
import { page } from './navigation.js';
import { dialogForm, isoDate, dateInput } from './forms.js';

export function trackingTable(tracking, order, editable) {
    return `<section class="panel"><h2>Документы и оплаты</h2><div class="table-wrap"><table aria-label="Документы и оплаты рейсов">
        <thead><tr><th>Рейс</th><th>Получено от перевозчика</th><th>Выставлено заказчику</th><th>Оплата перевозчику</th><th>Оплата заказчика</th><th>Действия</th></tr></thead>
        <tbody>${tracking.map(item => `<tr><td>№ ${item.tripId}</td><td>${date(item.documentsReceived)}</td><td>${date(item.documentsSent)}</td>
            <td>${item.carrierPaid ? 'Оплачено' : 'Ожидается'} · ${date(item.carrierDueDate)}${item.carrierBankDays == null ? '' : ` · ${item.carrierBankDays} банк. дн.`}</td>
            <td>${item.customerPaid ? 'Оплачено' : 'Ожидается'} · ${date(item.customerDueDate)}${item.customerBankDays == null ? '' : ` · ${item.customerBankDays} банк. дн.`}</td>
            <td><div class="row">${actionButton('Расчёты', 'trip-settlement', `data-id="${item.tripId}"`)}
            ${editable && order.status !== 'CANCELLED' ? actionButton('Изменить', 'trip-tracking', `data-id="${item.tripId}"`)
                + actionButton('Данные для Excel', 'trip-payment-plan', `data-id="${item.tripId}"`) : ''}</div></td></tr>`).join('')}</tbody></table></div></section>`;
}

export async function paymentPlanForm(order, trip, item) {
    const path = companyPath();
    const version = runtime.navigation;
    try {
        const entities = await request(`${path}/legal-entities`);
        if (runtime.navigation !== version || modal.open) return;
        dialogForm(`Данные оплаты рейса № ${trip.id}`, `<label>Наша организация<select name="payerId"><option value="">Не выбрана</option>
            ${entities.map(entity => `<option value="${entity.id}" ${item.payerId === entity.id ? 'selected' : ''}>${text(entity.name)}</option>`).join('')}</select></label>`
            + input('Расчётный счёт перевозчика', 'carrierAccount', item.carrierAccount, 'maxlength="42"')
            + input('БИК / SWIFT перевозчика', 'carrierSwift', item.carrierSwift, 'maxlength="11"')
            + input('Плановая сумма в тенге', 'paymentPlanKzt', String(item.paymentPlanKzt ?? '').replace('.', ','),
                'inputmode="decimal" maxlength="16" pattern="[0-9]{1,13}([,.][0-9]{1,2})?"')
            + input('Плановая сумма от клиента, ₸', 'customerPlanKzt', String(item.customerPlanKzt ?? '').replace('.', ','),
                'inputmode="decimal" maxlength="16" pattern="[0-9]{1,13}([,.][0-9]{1,2})?"')
            + '<p class="wide muted small">Если сумма не указана, реестр возьмёт ставку перевозчика в тенге. Для ставки в другой валюте укажите согласованную сумму в тенге.</p>',
            'Сохранить', async data => {
                const payload = Object.fromEntries(data);
                payload.payerId = payload.payerId ? Number(payload.payerId) : null;
                payload.paymentPlanKzt = payload.paymentPlanKzt ? payload.paymentPlanKzt.replace(',', '.') : null;
                payload.customerPlanKzt = payload.customerPlanKzt ? payload.customerPlanKzt.replace(',', '.') : null;
                await request(`${path}/orders/${order.id}/trips/${trip.id}/payment-plan`, 'PUT', payload);
                await page('detail', order.id);
            });
    } catch (error) { if (!showSessionError(error)) showNotice(error.message); }
}

export function trackingForm(order, item) {
    dialogForm(`Документы и оплаты рейса № ${item.tripId}`,
        dateInput('Документы получены', 'documentsReceived', item.documentsReceived, false)
        + dateInput('Документы выставлены', 'documentsSent', item.documentsSent, false)
        + dateInput('Срок оплаты перевозчику', 'carrierDueDate', item.carrierDueDate, false)
        + dateInput('Срок оплаты заказчика', 'customerDueDate', item.customerDueDate, false)
        + input('Банковских дней перевозчику', 'carrierBankDays', item.carrierBankDays, 'type="number" min="0" max="365"')
        + input('Банковских дней заказчику', 'customerBankDays', item.customerBankDays, 'type="number" min="0" max="365"')
        + dateInput('От какой даты считать срок перевозчика', 'carrierBase', '', false)
        + dateInput('От какой даты считать срок заказчика', 'customerBase', '', false)
        + actionButton('Посчитать срок перевозчика', 'carrier-calculate') + actionButton('Посчитать срок заказчика', 'customer-calculate')
        + `<label class="row"><input type="checkbox" name="carrierPaid" ${item.carrierPaid ? 'checked' : ''}>Перевозчику оплачено</label>
            <label class="row"><input type="checkbox" name="customerPaid" ${item.customerPaid ? 'checked' : ''}>Заказчик оплатил</label>`, 'Сохранить', async data => {
            const payload = Object.fromEntries(data);
            delete payload.carrierBase;
            delete payload.customerBase;
            for (const name of ['documentsReceived', 'documentsSent', 'carrierDueDate', 'customerDueDate']) payload[name] = isoDate(payload[name]);
            for (const name of ['carrierBankDays', 'customerBankDays']) payload[name] = payload[name] === '' ? null : Number(payload[name]);
            payload.carrierPaid = data.has('carrierPaid');
            payload.customerPaid = data.has('customerPaid');
            await request(`${companyPath()}/orders/${order.id}/trips/${item.tripId}/tracking`, 'PUT', payload);
            await page('detail', order.id);
        });
    const form = modal.querySelector('form');
    for (const prefix of ['carrier', 'customer']) {
        form.querySelector(`[data-action=${prefix}-calculate]`).addEventListener('click', () => {
            const base = form.elements.namedItem(`${prefix}Base`);
            const documentDate = form.elements.namedItem(prefix === 'carrier' ? 'documentsReceived' : 'documentsSent');
            const days = form.elements.namedItem(`${prefix}BankDays`);
            const start = base.value ? base : documentDate;
            if (!start.value || !start.checkValidity() || days.value === '' || !days.checkValidity()) {
                form.querySelector('.form-error').textContent = 'Укажите дату отсчёта и число банковских дней';
                return;
            }
            let iso;
            try {
                iso = isoDate(start.value);
            } catch {
                form.querySelector('.form-error').textContent = 'Проверьте дату отсчёта';
                return;
            }
            const deadline = new Date(`${iso}T00:00:00Z`);
            let remaining = Number(days.value);
            while (remaining > 0) {
                deadline.setUTCDate(deadline.getUTCDate() + 1);
                if (![0, 6].includes(deadline.getUTCDay())) remaining--;
            }
            form.elements.namedItem(`${prefix}DueDate`).value = date(deadline.toISOString().slice(0, 10));
            form.querySelector('.form-error').textContent = '';
        });
    }
}
