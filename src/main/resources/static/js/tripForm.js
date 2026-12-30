import { companyPath, request, showNotice, input } from './core.js';
import { page } from './navigation.js';
import { dialogForm, amountFields, payloadForAmount, directoryField, linkCounterparty } from './forms.js';

export function tripForm(order, trip, entries) {
    const path = `${companyPath()}/orders/${order.id}/trips${trip ? `/${trip.id}` : ''}`;
    const rules = 'required maxlength="150"';
    dialogForm(trip ? 'Изменить рейс' : 'Добавить рейс',
        input('Откуда', 'origin', trip?.origin ?? order.origin, rules) + input('Куда', 'destination', trip?.destination ?? order.destination, rules)
        + directoryField('Перевозчик', 'carrier', trip?.carrier, trip?.carrierId, entries) + input('Водитель', 'driver', trip?.driver, rules)
        + input('Телефон перевозчика', 'carrierPhone', trip?.carrierPhone, 'type="tel" maxlength="40"')
        + input('Телефон водителя', 'driverPhone', trip?.driverPhone, 'type="tel" maxlength="40"')
        + input('Госномер ТС', 'vehicle', trip?.vehicle, 'required maxlength="40" autocapitalize="characters"')
        + input('Уточнение маршрута', 'routeDetails', trip?.routeDetails, 'maxlength="500"')
        + (order.finance ? amountFields('Ставка перевозчика', 'cost', trip?.cost, trip?.currency ?? order.finance.currency, trip?.vatIncluded) : ''),
        'Сохранить рейс', async data => {
            const payload = payloadForAmount(data, 'cost');
            linkCounterparty(payload, 'carrier', entries);
            await request(path, trip ? 'PUT' : 'POST', payload);
            await page('detail', order.id);
            showNotice('Рейс сохранён');
        });
}
