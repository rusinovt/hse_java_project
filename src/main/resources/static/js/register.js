import { app, text, tag, money, date, labelOrder, companyPath, request, downloadFile, showNotice, showSessionError, input, actionButton } from './core.js';
import { renderShell, heading } from './navigation.js';
import { numberCard } from './orders.js';
import { entityForm, exportPaymentsForm } from './entities.js';
import { dialogForm, isoDate, dateInput } from './forms.js';

export function renderFinanceRegister(company, rows) {
    const today = new Date();
    const now = [today.getFullYear(), String(today.getMonth() + 1).padStart(2, '0'), String(today.getDate()).padStart(2, '0')].join('-');
    const active = row => row.orderStatus !== 'CANCELLED';
    const overdue = (due, paid) => !paid && due && due < now;
    const late = row => active(row) && (overdue(row.carrierDueDate, row.carrierPaid) || overdue(row.customerDueDate, row.customerPaid));
    const actions = `<div class="row">${company.manages ? actionButton('Юрлица и реквизиты', 'new-payer') : ''}${actionButton('Аналитика по логистам', 'finance-period')}${actionButton('Скачать реестр оплат в Excel', 'export-payments', '', 'primary')}</div>`;
    renderShell(`${heading(company.name, 'Реестр финдиректора', actions)}<div class="stack"><section class="numbers">
        ${numberCard('Просрочены оплаты', rows.filter(late).length, true)}
        ${numberCard('Ждём документы', rows.filter(row => active(row) && !row.documentsReceived).length)}
        ${numberCard('Документы не выставлены', rows.filter(row => active(row) && row.documentsReceived && !row.documentsSent).length)}</section>
        <section class="panel"><div class="row"><label class="filter">Поиск по реестру<input type="search" id="finance-search" placeholder="Номер, заказчик или перевозчик"></label>
        <label class="filter-status">Действие<select id="finance-filter"><option value="">Все рейсы</option><option value="late">Просроченные оплаты</option>
        <option value="wait">Ждём документы</option><option value="send">Выставить документы</option><option value="open">Ожидается оплата</option></select></label></div>
        <div id="finance-rows"></div></section></div>`);
    const search = app.querySelector('#finance-search');
    const filter = app.querySelector('#finance-filter');
    const payment = (due, paid, enabled) => `<span class="${enabled && overdue(due, paid) ? 'danger' : ''}">${paid ? 'Оплачено' : 'Ожидается'} · ${date(due)}</span>`;
    const renderRows = () => {
        const query = search.value.trim().toLocaleLowerCase('ru');
        const filters = {late, wait: row => active(row) && !row.documentsReceived,
            send: row => active(row) && row.documentsReceived && !row.documentsSent,
            open: row => active(row) && (!row.carrierPaid || !row.customerPaid)};
        const visible = rows.filter(row => (!filter.value || filters[filter.value](row)) &&
            [labelOrder(row.orderId), String(row.tripId), row.client, row.carrier].some(value => value.toLocaleLowerCase('ru').includes(query)));
        app.querySelector('#finance-rows').innerHTML = visible.length ? `<div class="table-wrap"><table aria-label="Рейсы и расчёты"><thead><tr>
            <th>Заказ / рейс</th><th>Дата заявки</th><th>Заказчик</th><th>Перевозчик</th><th>Статус</th><th>Документы от перевозчика</th>
            <th>Документы заказчику</th><th>Оплата перевозчику</th><th>Оплата заказчика</th></tr></thead><tbody>${visible.map(row => `<tr>
            <td><button class="text-button" data-action="open-order" data-id="${row.orderId}">${labelOrder(row.orderId)}</button><br>Рейс № ${row.tripId}</td>
            <td>${text(new Date(row.orderCreatedAt).toLocaleDateString('ru-RU'))}</td><td>${text(row.client)}</td><td>${text(row.carrier)}</td>
            <td>${tag(row.orderStatus)}</td><td>${date(row.documentsReceived)}</td><td>${date(row.documentsSent)}</td>
            <td>${payment(row.carrierDueDate, row.carrierPaid, active(row))}</td><td>${payment(row.customerDueDate, row.customerPaid, active(row))}</td></tr>`).join('')}</tbody></table></div>`
            : '<p class="empty">Подходящих рейсов нет.</p>';
    };
    search.addEventListener('input', renderRows);
    filter.addEventListener('change', renderRows);
    renderRows();
    app.querySelector('[data-action=new-payer]')?.addEventListener('click', () => void entityForm());
    app.querySelector('[data-action=export-payments]').addEventListener('click', () => void exportPaymentsForm());
    app.querySelector('[data-action=finance-period]').addEventListener('click', () => dialogForm('Аналитика по логистам',
        '<p class="wide">Закрытые рейсы за период по дате создания заказа. Прибыль сгруппирована по валютам, оплаты указаны в тенге.</p>'
        + dateInput('С даты', 'from', '') + dateInput('По дату', 'to', ''), 'Показать', async data => {
            const query = new URLSearchParams({from: isoDate(data.get('from')), to: isoDate(data.get('to'))});
            const totals = await request(`${companyPath()}/finance-register/period?${query}`);
            renderShell(`${heading(company.name, 'Аналитика по логистам', `<div class="row">${actionButton('К реестру', 'finance-register')}${actionButton('Скачать Excel', 'period-export', '', 'primary')}</div>`)}
                <section class="panel"><p>${date(isoDate(data.get('from')))} — ${date(isoDate(data.get('to')))}</p>
                ${totals.length ? `<div class="table-wrap"><table><thead><tr><th>Логист</th><th>Валюта</th><th>Рейсов</th><th>С рассчитанной прибылью</th><th>Чистая прибыль</th><th>Учтено от клиентов, ₸</th><th>Учтено перевозчикам, ₸</th></tr></thead>
                    <tbody>${totals.map(row => `<tr><td>${text(row.logistician)}</td><td>${row.currency}</td><td>${row.trips}</td><td>${row.calculated}</td>
                    <td>${money(row.calculated ? row.net : null, row.currency)}</td><td>${money(row.customerPaidKzt, 'KZT')}</td><td>${money(row.carrierPaidKzt, 'KZT')}</td></tr>`).join('')}</tbody></table></div>` : '<p class="empty">Закрытых рейсов за период нет.</p>'}</section>`);
            app.querySelector('[data-action=period-export]').addEventListener('click', async () => {
                try { downloadFile(await request(`${companyPath()}/finance-register/period/export?${query}`), 'Аналитика по логистам.xlsx'); }
                catch (error) { if (!showSessionError(error)) showNotice(error.message); }
            });
        }));
}
