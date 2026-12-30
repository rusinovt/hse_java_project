import { app, permissionNames, text, companyPath, request, input, actionButton } from './core.js';
import { loadCompanies } from './auth.js';
import { renderShell, heading, page } from './navigation.js';
import { dialogForm, confirmation } from './forms.js';
import { assignRoleForm, roleForm } from './roles.js';
import { invitationForm } from './profiles.js';

export function renderCompany(company, roles, members) {
    renderShell(`${heading('Настройки компании', company.name, actionButton('Изменить название', 'rename-company'))}
        <div class="stack"><section class="panel stack">
            <div class="row between"><h2>Сотрудники</h2><div class="row">${actionButton('Назначить роль', 'assign-role')}
                ${company.owned && roles.length ? actionButton('Пригласить сотрудника', 'invite-employee', '', 'primary') : ''}</div></div>
            <div class="table-wrap"><table aria-label="Сотрудники компании"><thead><tr><th>ФИО</th><th>Email</th><th>Роль</th><th>Действия</th></tr></thead>
            <tbody>${members.map(member => `<tr><td>${text(member.fullName)}</td><td>${text(member.email)}</td><td>${text(member.roleName)}</td><td>
            ${member.owner ? '—' : `<div class="row">${actionButton('Изменить роль', 'edit-member', `data-id="${member.id}"`)}
            ${actionButton('Убрать доступ', 'remove-member', `data-id="${member.id}"`, 'danger')}
            ${actionButton('Передать владение', 'transfer', `data-id="${member.id}"`)}</div>`}</td></tr>`).join('')}</tbody></table></div>
        </section><section class="panel stack"><div class="row between"><h2>Роли</h2>${actionButton('Новая роль', 'new-role')}</div>
            <div class="table-wrap"><table aria-label="Роли компании"><thead><tr><th>Название</th><th>Права</th><th>Действия</th></tr></thead><tbody>
            ${roles.map(role => `<tr><td>${text(role.name)}</td><td>${role.permissions.map(key => permissionNames[key]).join(', ') || 'Нет прав'}</td>
            <td><div class="row">${actionButton('Изменить', 'edit-role', `data-id="${role.id}"`)}${actionButton('Удалить роль', 'delete-role', `data-id="${role.id}"`, 'danger')}</div></td></tr>`).join('')}</tbody></table></div>
        </section></div>`);
    const path = companyPath();
    app.querySelector('[data-action=rename-company]').addEventListener('click', () => dialogForm('Название компании',
        input('Название', 'name', company.name, 'required maxlength="150"'), 'Сохранить', async data => {
            await request(path, 'PATCH', Object.fromEntries(data));
            await loadCompanies();
            await page('company');
        }));
    app.querySelector('[data-action=assign-role]').addEventListener('click', () => assignRoleForm(path, roles));
    app.querySelector('[data-action=invite-employee]')?.addEventListener('click', () => invitationForm(path, roles));
    app.querySelector('[data-action=new-role]').addEventListener('click', () => roleForm(path));
    app.querySelectorAll('[data-action=edit-role]').forEach(button => button.addEventListener('click', () =>
        roleForm(path, roles.find(role => role.id === Number(button.dataset.id)))));
    app.querySelectorAll('[data-action=delete-role]').forEach(button => button.addEventListener('click', () => {
        const role = roles.find(item => item.id === Number(button.dataset.id));
        confirmation('Удалить роль?', role.name, 'Удалить', async () => {
            await request(`${path}/roles/${role.id}`, 'DELETE');
            await page('company');
        });
    }));
    for (const button of app.querySelectorAll('[data-action=edit-member],[data-action=remove-member],[data-action=transfer]')) {
        const member = members.find(item => item.id === Number(button.dataset.id));
        button.addEventListener('click', () => {
            if (button.dataset.action === 'edit-member') assignRoleForm(path, roles, member);
            if (button.dataset.action === 'remove-member') confirmation('Убрать доступ сотрудника?', member.email, 'Убрать доступ', async () => {
                await request(`${path}/members/${member.id}`, 'DELETE');
                await page('company');
            });
            if (button.dataset.action === 'transfer') confirmation('Передать владение компанией?',
                `${member.fullName} станет владельцем. Предыдущий владелец потеряет доступ к компании.`, 'Передать владение', async () => {
                    await request(`${path}/transfer`, 'POST', {accountId: member.id});
                    await loadCompanies();
                    await page('orders');
                });
        });
    }
}
