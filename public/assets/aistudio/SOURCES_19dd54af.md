# Источники и методологические основания

## Свет и небосвод

- **CIE Standard General Sky / ISO 15469:2004 / CIE S 011:2003** — официальное описание стандартных распределений яркости небосвода: <https://www.cie.co.at/publications/spatial-distribution-daylight-cie-standard-general-sky>.
- **ISO Online Browsing Platform, ISO 15469:2004** — область применения распределений: <https://www.iso.org/obp/ui/?iso:std:iso:15469:ed-2:v1:en>.
- **NOAA Global Monitoring Laboratory Solar Calculator** — приближённые уравнения для солнечной позиции; в световом модуле применяются только для ориентации яркостного распределения неба: <https://gml.noaa.gov/grad/solcalc/solareqns.PDF>.
- **CIE S 026/E:2018** — α-opic quantities и melanopic EDI: <https://cie.co.at/publications/cie-system-metrology-optical-radiation-iprgc-influenced-responses-light>.
- **OpenStreetMap 3D tagging** — форматы height/levels/building parts: <https://wiki.openstreetmap.org/wiki/Simple_3D_Buildings>.
- **Overpass API** — получение OSM геометрии: <https://wiki.openstreetmap.org/wiki/Overpass_API>.
- **Copernicus DEM** — сведения о моделях поверхности/рельефа; при объединении зданий с OSM предпочтителен bare-earth DTM, чтобы не считать здания дважды: <https://dataspace.copernicus.eu/explore-data/data-collections/copernicus-contributing-missions/collections-description/COP-DEM>.

## Process S / Process C

- **Borbély, A.A. (1982). A two process model of sleep regulation. Human Neurobiology 1, 195–204.** Исходная двухпроцессная модель: Process S и Process C. <https://doi.org/10.1007/BF01207350>.
- **Borbély & Achermann (1999). Sleep homeostasis and models of sleep regulation. Journal of Biological Rhythms 14(6), 557–568.** Обзор гомеостатических и циркадных моделей. <https://doi.org/10.1177/074873099129000894>.
- **Rusterholz, Dürr & Achermann (2010). Inter-individual differences in the dynamics of sleep homeostasis. SLEEP 33(4), 491–498.** Индивидуальная подгонка Process S по slow-wave activity; в небольшой выборке из 8 здоровых молодых мужчин оценён диапазон time constants τ buildup 14.1–26.4 h и τ decline 1.2–2.9 h. <https://pubmed.ncbi.nlm.nih.gov/20394318/>.
- **Individualized performance prediction of sleep-deprived individuals with the two-process model (2008).** Формулы Process S и пятигармонического Process C для индивидуального моделирования. <https://doi.org/10.1152/japplphysiol.00877.2007>.

## Актиграфия и стадии сна

- **Fekedulegn et al. (2020). Actigraphy-Based Assessment of Sleep Parameters. Annals of Work Exposures and Health 64(4), 350–367.** Определения показателей актиграфии, ограничения и различия в определении sleep onset: <https://pmc.ncbi.nlm.nih.gov/articles/PMC7191872/>.
- **Yuan et al. (2024). A systematic review of the performance of actigraphy in measuring sleep stages. Journal of Sleep Research 33(5), e14143.** Восемь исследований сравнивали актиграфию с PSG; методологическая неоднородность высока, данных недостаточно для сильных количественных выводов. <https://pubmed.ncbi.nlm.nih.gov/38384163/>.

## Переменная длительность ультрадианных циклов

- **Ultradian sleep cycles: Frequency, duration, and associations with individual and environmental factors — a retrospective study (2023/2024). Sleep Health 10(1), S52–S62.** 6064 PSG-цикла у 369 участников; медиана 96 мин, среднее 99.5 мин, межцикловой CV 29.3%; распределение не нормальное, первый цикл короче последующих, индивидуальные различия существенны. Выборка включала взрослых 19–35 и 55–80 лет, поэтому prior нельзя считать возрастно-сопоставимым для подростков. <https://doi.org/10.1016/j.sleh.2023.09.002>.

## Сонная инерция и минимальная длительность сна

- **Tassi & Muzet (2000). Sleep inertia. Sleep Medicine Reviews 4(4), 341–353.** Сонная инерция зависит от нескольких факторов, включая предшествующую стадию сна и циркадную фазу; пробуждение из slow-wave sleep может усиливать инерцию. <https://doi.org/10.1053/smrv.2000.0098>.
- **American Academy of Sleep Medicine (2016). Recommended Amount of Sleep for Pediatric Populations: A Consensus Statement.** Рекомендация 8–10 часов для подростков 13–18 лет. <https://pmc.ncbi.nlm.nih.gov/articles/PMC4877308/>.

## Географический источник

- **Yandex Maps, адресная метка** — Судостроительная улица, 27к3, Москва; ранее использованные координаты 55.684391, 37.678478: <https://yandex.com/maps/213/moscow/house/sudostroitelnaya_ulitsa_27k3/Z04YcABoTUIPQFtvfXp5dX9qZQ%3D%3D/>.

## Методологические ограничения

- Популяционные параметры не являются персональными измерениями.
- Указанные исследования относятся к разным выборкам и протоколам; их параметры нельзя считать универсальными.
- Для персональной прогностической модели требуются собственные longitudinal data, PSG/EEG для стадий и SWA, биологическая фаза для Process C, а также отложенная валидация.
- Все OSM-derived данные требуют атрибуции и соблюдения ODbL.
