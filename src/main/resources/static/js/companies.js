import { app, state, text, request, showNotice, input, actionButton } from './core.js';
import { renderShell, heading, page } from './navigation.js';
import { dialogForm, confirmation } from './forms.js';

export function renderCompanies(archived) {
    const listed = state.profile.globalAdmin || !state.ownerAccount
        ? state.companies : state.companies.filter(company => company.owned);
    const testActions = company => {
        if (!state.profile.globalAdmin) return '';
        const attrs = `data-id="${company.id}"`;
        return actionButton(company.testCompany ? 'Снять тестовую отметку' : 'Пометить тестовой', 'company-test-mark', attrs)
            + (company.testCompany ? actionButton('Удалить безвозвратно', 'company-test-purge', attrs, 'danger') : '');
    };
    const testLabel = company => company.testCompany ? '<span class="pill">Тестовая</span>' : '';
    renderShell(`${heading('Кабинет', 'Компании', state.canCreateCompany ? actionButton('Создать компанию', 'new-company', '', 'primary') : '')}
        <section class="panel stack">${listed.length ? listed.map(company => `<div class="row between">
            <div><h2>${text(company.name)} ${company.id === state.companyId ? '<span class="pill">Текущая</span>' : ''} ${testLabel(company)}</h2>
            <p class="muted">БИК / SWIFT: ${text(company.bic || '—')}</p></div><div class="row">
            ${actionButton('Открыть', 'select-company', `data-id="${company.id}"`)}
            ${company.manages ? actionButton('Изменить БИК', 'company-bic', `data-id="${company.id}"`) : ''}
            ${company.owned ? actionButton('Архивировать', 'archive-company', `data-id="${company.id}"`, 'danger') : ''}
            ${testActions(company)}</div></div>`).join('')
            : '<p class="empty">Доступных компаний пока нет.</p>'}</section>
        ${archived.length ? `<section class="panel stack"><h2>Архив компаний</h2>${archived.map(company => `<div class="row between">
            <span>${text(company.name)} · БИК / SWIFT: ${text(company.bic || '—')} ${testLabel(company)}</span>
            <div class="row">${actionButton('Восстановить', 'restore-company', `data-id="${company.id}"`)}${testActions(company)}</div></div>`).join('')}</section>` : ''}`);
    for (const button of app.querySelectorAll('[data-action=company-test-mark], [data-action=company-test-purge]')) {
        const company = [...listed, ...archived].find(item => item.id === Number(button.dataset.id));
        const path = `/api/companies/${company.id}`;
        if (button.dataset.action === 'company-test-mark') {
            button.addEventListener('click', () => confirmation(company.testCompany ? 'Снять тестовую отметку?' : 'Пометить компанию тестовой?',
                `${company.name} (#${company.id}). ${company.testCompany ? 'Удаление станет недоступно.' : 'Используйте эту отметку только для тестовых данных.'}`,
                company.testCompany ? 'Снять отметку' : 'Пометить тестовой', async () => {
                    await request(`${path}/test-classification`, 'PUT', {testCompany: !company.testCompany});
                    await page('companies');
                }));
        } else {
            button.addEventListener('click', () => dialogForm('Удалить тестовую компанию безвозвратно?',
                `<p class="wide">Компания «${text(company.name)}» (#${company.id}), её заказы, рейсы, оплаты и документы будут удалены без возможности восстановления в приложении. Аккаунты пользователей сохранятся.</p>`
                + input('Введите точное название компании', 'name', '', 'required maxlength="150" autocomplete="off"'),
                'Удалить безвозвратно', async data => {
                    await request(`${path}/purge-test`, 'POST', {name: data.get('name')});
                    await page('companies');
                    showNotice('Тестовая компания удалена');
                }, true));
        }
    }
}
