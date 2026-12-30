import { app, text, companyPath, request, input, actionButton } from './core.js';
import { renderShell, heading, page } from './navigation.js';
import { dialogForm } from './forms.js';

export function renderDirectory(company, entries) {
    const editable = company.permissions.includes('ORDERS_EDIT');
    renderShell(`${heading(company.name, 'Справочники')}<div class="stack">${[['CLIENT', 'Заказчики'], ['CARRIER', 'Перевозчики']]
        .map(([kind, title]) => `<section class="panel stack"><div class="row between"><h2>${title}</h2>
            ${editable ? actionButton('Добавить', 'new-party', `data-kind="${kind}"`, 'primary') : ''}</div>
            <label>Поиск по названию или ИИН/БИН/ИНН<input type="search" data-filter="${kind}"></label>
            <div class="table-wrap"><table><thead><tr><th>Название</th><th>ИИН/БИН/ИНН</th><th>Телефон</th>${editable ? '<th>Действия</th>' : ''}</tr></thead>
            <tbody data-entries="${kind}"></tbody></table></div></section>`).join('')}</div>`);
    const path = companyPath();
    const edit = (kind, entry) => dialogForm(entry ? 'Изменить контрагента' : 'Добавить контрагента',
        input('Полное название', 'legalName', entry?.legalName, 'required maxlength="150"')
        + input('ИИН/БИН/ИНН', 'taxId', entry?.taxId, 'required inputmode="numeric" pattern="[0-9]{10,12}" maxlength="12"')
        + input('Телефон', 'phone', entry?.phone, 'type="tel" maxlength="40"'), 'Сохранить', async data => {
            await request(`${path}/directory${entry ? `/${entry.id}` : ''}`, entry ? 'PUT' : 'POST', {kind, ...Object.fromEntries(data)});
            await page('directory');
        });
    for (const search of app.querySelectorAll('[data-filter]')) {
        const kind = search.dataset.filter;
        const body = app.querySelector(`[data-entries=${kind}]`);
        const render = () => {
            const query = search.value.trim().toLocaleLowerCase('ru');
            body.innerHTML = entries.filter(entry => entry.kind === kind && (entry.legalName.toLocaleLowerCase('ru').includes(query) || entry.taxId.includes(query)))
                .map(entry => `<tr><td>${text(entry.legalName)}</td><td>${text(entry.taxId)}</td><td>${text(entry.phone || '—')}</td>
                ${editable ? `<td>${actionButton('Изменить', 'edit-party', `data-id="${entry.id}"`)}</td>` : ''}</tr>`).join('')
                || `<tr><td colspan="${editable ? 4 : 3}" class="muted">Записей нет</td></tr>`;
            body.querySelectorAll('[data-action=edit-party]').forEach(button => button.addEventListener('click', () =>
                edit(kind, entries.find(entry => entry.id === Number(button.dataset.id)))));
        };
        search.addEventListener('input', render);
        render();
    }
    app.querySelectorAll('[data-action=new-party]').forEach(button => button.addEventListener('click', () => edit(button.dataset.kind)));
}
