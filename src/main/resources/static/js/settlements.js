import { app, runtime, text, formatNumber, currencies, money, labelOrder, companyPath, request, showNotice, showSessionError, input, actionButton } from './core.js';
import { renderShell, heading } from './navigation.js';
import { numberCard } from './orders.js';
import { dialogForm, isoDate, dateInput } from './forms.js';

export async function settlementPage(order, trip, editable) {
    const version = ++runtime.navigation;
    const path = `${companyPath()}/orders/${order.id}/trips/${trip.id}/settlement`;
    const categories = {DOWNTIME: 'Простой', PENALTY: 'Штраф', OTHER: 'Прочее'};
    const directions = {CARRIER: 'Перевозчику', CUSTOMER: 'От заказчика'};
    try {
        const data = await request(path);
        if (version !== runtime.navigation) return;
        const balance = (name, value) => `<section class="panel stack"><h2>${name}</h2><p>План: ${money(value.total, 'KZT')}</p>
            <p>Учтено: ${money(value.paid, 'KZT')}${value.percent == null ? '' : ` · ${formatNumber.format(value.percent)}%`}</p>
            <p>Остаток: ${money(value.remaining, 'KZT')}</p></section>`;
        const profit = data.profit;
        renderShell(`${heading(labelOrder(order.id), `Расчёты по рейсу № ${trip.id}`, actionButton('К заказу', 'open-order', `data-id="${order.id}"`))}
            <div class="stack"><section class="panel stack"><h2>Чистая прибыль</h2>${profit ? `<div class="numbers">
                ${numberCard('Доход', money(profit.income, profit.currency))}${numberCard('Расход', money(profit.expense, profit.currency))}
                ${numberCard('НДС', money(profit.vat, profit.currency))}${numberCard('КПН', money(profit.incomeTax, profit.currency))}
                ${numberCard('Итог', money(profit.net, profit.currency), true)}</div>` : `<p>${text(data.profitPending)}</p>`}</section>
            <div class="detail-grid">${balance('Оплата от заказчика', data.customer)}${balance('Оплата перевозчику', data.carrier)}</div>
            <section class="panel stack"><div class="row between"><h2>Корректировки</h2>${editable && !order.documentsIssued ? actionButton('Добавить корректировку', 'add-adjustment') : ''}</div>
                ${data.adjustments.length ? `<ul class="history">${data.adjustments.map(item => `<li>${categories[item.category]} · клиенту ${money(item.customerAmount, order.finance.currency)} · перевозчику ${money(item.carrierAmount, trip.currency)}<br>${text(item.explanation)}</li>`).join('')}</ul>` : '<p class="muted">Корректировок нет.</p>'}</section>
            <section class="panel stack"><div class="row between"><h2>Учтённые платежи</h2>${editable ? actionButton('Учесть платёж', 'add-payment', '', 'primary') : ''}</div>
                ${data.payments.length ? `<ul class="history">${data.payments.map(item => `<li>${directions[item.direction]} · ${money(item.amountKzt, 'KZT')}</li>`).join('')}</ul>` : '<p class="muted">Платежей пока нет.</p>'}</section></div>`);
        const refresh = () => settlementPage(order, trip, editable);
        const amount = 'inputmode="decimal" required maxlength="17" pattern="-?[0-9]{1,13}([,.][0-9]{1,2})?"';
        app.querySelector('[data-action=add-adjustment]')?.addEventListener('click', () => dialogForm('Корректировка', `<label>Статья<select name="category">
            ${Object.entries(categories).map(([id, name]) => `<option value="${id}">${name}</option>`).join('')}</select></label>`
            + input(`Сумма клиента, ${order.finance.currency}`, 'customerAmount', '0', amount)
            + input(`Сумма перевозчика, ${trip.currency}`, 'carrierAmount', '0', amount)
            + input('Пояснение бухгалтеру', 'explanation', '', 'required maxlength="300"'), 'Сохранить', async data => {
                const payload = Object.fromEntries(data);
                for (const key of ['customerAmount', 'carrierAmount']) payload[key] = payload[key].replace(',', '.');
                await request(`${path}/adjustments`, 'POST', payload);
                await refresh();
            }));
        app.querySelector('[data-action=add-payment]')?.addEventListener('click', () => dialogForm('Учесть фактический платёж',
            `<label>Направление<select name="direction">${Object.entries(directions).map(([id, name]) => `<option value="${id}">${name}</option>`).join('')}</select></label>
             <label>Валюта платежа<select name="currency">${Object.entries(currencies).map(([id, name]) => `<option value="${id}">${name}</option>`).join('')}</select></label>`
            + input('Фактическая сумма', 'amount', '', 'inputmode="decimal" required maxlength="16" pattern="[0-9]{1,13}([,.][0-9]{1,2})?"')
            + dateInput('День оплаты для курса', 'paidOn', '', false)
            + input('Курс НБК на день оплаты, ₸ за единицу', 'kztPerUnit', '', 'inputmode="decimal" maxlength="21" pattern="[0-9]{1,10}([,.][0-9]{1,10})?"')
            + '<p class="wide muted small">Для платежа в тенге курс не нужен. В реестре хранится сумма в тенге.</p>', 'Учесть платёж', async data => {
                const payload = Object.fromEntries(data);
                payload.amount = payload.amount.replace(',', '.');
                payload.paidOn = isoDate(payload.paidOn);
                payload.kztPerUnit = payload.kztPerUnit ? payload.kztPerUnit.replace(',', '.') : null;
                await request(`${path}/payments`, 'POST', payload);
                await refresh();
            }));
    } catch (error) { if (!showSessionError(error)) showNotice(error.message); }
}
