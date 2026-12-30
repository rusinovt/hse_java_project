import { app, statuses, text, tag, money, date, transportType, labelOrder, input, actionButton } from './core.js';
import { renderShell, heading } from './navigation.js';

export function numberCard(label, value, highlight = false) {
    return `<div class="panel number ${highlight ? 'highlight' : ''}"><span class="small">${label}</span><strong>${text(value)}</strong></div>`;
}

export function renderOrders(company, orders) {
    if (!company || !company.permissions.includes('ORDERS_READ')) {
        const message = company ? 'У вашей роли пока нет доступа к заказам.' : 'Чтобы открыть рабочий кабинет, попросите владельца добавить ваш аккаунт в компанию.';
        renderShell(`${heading('Кабинет', 'Заказы')}<div class="panel empty">${message}</div>`);
        return;
    }
    const editable = company.permissions.includes('ORDERS_EDIT');
    const finance = company.permissions.includes('FINANCE');
    const active = orders.filter(order => !['CLOSED', 'CANCELLED'].includes(order.status));
    renderShell(`${heading(company.name, 'Заказы', editable ? actionButton('Новый заказ', 'new-order', '', 'primary') : '')}
        <div class="stack"><section class="numbers" aria-label="Сводка заказов">
            ${numberCard('Всего заказов', orders.length)}${numberCard('Активные', active.length, true)}
            ${numberCard('В пути', orders.filter(order => order.status === 'IN_TRANSIT').length)}
            ${numberCard('Закрытые', orders.filter(order => order.status === 'CLOSED').length)}
        </section><section class="panel" aria-label="Реестр заказов"><div class="row">
            <label class="filter">Поиск по реестру<input type="search" id="search" placeholder="Номер, клиент, перевозчик или маршрут"></label>
            <label class="filter-status">Статус<select id="status-filter"><option value="">Все статусы</option>
                ${Object.entries(statuses).map(([key, name]) => `<option value="${key}">${name}</option>`).join('')}</select></label>
            <label>Тип перевозки<select id="type-filter"><option value="">Все типы</option><option value="true">Внутренняя</option>
                <option value="false">Международная</option><option value="null">Не указан</option></select></label>
        </div><div id="orders-list"></div></section></div>`);
    const search = app.querySelector('#search');
    const filter = app.querySelector('#status-filter');
    const typeFilter = app.querySelector('#type-filter');
    const renderRows = () => {
        const query = search.value.trim().toLocaleLowerCase('ru');
        const rows = orders.filter(order => (!filter.value || order.status === filter.value)
            && (!typeFilter.value || String(order.domestic ?? null) === typeFilter.value)
            && [labelOrder(order.id), order.client, order.carriers ?? '', order.origin, order.destination].some(value => value.toLocaleLowerCase('ru').includes(query)));
        app.querySelector('#orders-list').innerHTML = rows.length ? `<div class="table-wrap"><table aria-label="Заказы компании"><thead><tr>
            <th>Заказ</th><th>Клиент</th><th>Перевозчики</th><th>Маршрут</th><th>Тип</th><th>Погрузка</th><th>Статус</th>${finance ? '<th>Ставка без НДС</th><th>Маржа</th>' : ''}
            </tr></thead><tbody>${rows.map(order => `<tr><td><button class="text-button" data-action="open-order" data-id="${order.id}">${labelOrder(order.id)}</button></td>
            <td>${text(order.client)}</td><td>${text(order.carriers || '—')}</td><td>${text(order.origin)} → ${text(order.destination)}</td><td>${transportType(order.domestic)}</td><td>${date(order.loadDate)}</td>
            <td>${tag(order.status)}</td>${finance ? `<td>${money(order.finance.incomeWithoutVat ?? order.finance.income, order.finance.currency)}</td><td>${money(order.finance.margin, order.finance.currency)}</td>` : ''}</tr>`).join('')}</tbody></table></div>`
            : `<p class="empty">${orders.length ? 'По этим условиям заказов нет.' : 'В реестре ещё нет заказов.'}</p>`;
    };
    search.addEventListener('input', renderRows);
    filter.addEventListener('change', renderRows);
    typeFilter.addEventListener('change', renderRows);
    renderRows();
}
