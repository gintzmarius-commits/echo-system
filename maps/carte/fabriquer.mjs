// Fabrique les deux styles de la carte d'Echo-maps, jour et nuit, pour le PC et le téléphone : npm i @versatiles/style@9.3.1 && node fabriquer.mjs
// types.json : comment dire en français ce qu'est un lieu.
// Données : OpenStreetMap, servies par VersaTiles (versatiles.org, sans clé ni compte).
import { osm } from '@versatiles/style';
import { copyFileSync, mkdirSync, writeFileSync } from 'node:fs';

const T = 'https://tiles.versatiles.org';
const POI = { labelPoi: '#6B7280', labelPoiFood: '#D9731A', labelPoiShop: '#2A6FDB', labelPoiHealth: '#DB3B4B', labelPoiCulture: '#7A45E0', labelPoiNature: '#1E9A58' };
const jour = {
  background: '#F5F6FB', land: '#F5F6FB', water: '#B5D5FC', glacier: '#FFFFFF', natureWood: '#C3E8CF', natureGrass: '#D5F0DC', naturePark: '#CDEED7',
  natureAgriculture: '#EDF5E9', natureSand: '#FBF3DC', natureRock: '#ECEDF2', natureWetland: '#CFEAE4', natureLeisure: '#DDF2E3',
  areaResidential: '#F1F2F8', areaCommercial: '#F3F0FB', areaIndustrial: '#EEF0F5', areaWaste: '#E6E6E2', areaBurial: '#DCEBDF', siteParking: '#E8EAF2',
  building: '#E6E8F2', buildingBg: '#D5D9E7', roadStreet: '#FFFFFF', roadStreetBg: '#DADEEA', roadTertiary: '#FFFFFF', roadTertiaryBg: '#CFD4E4',
  roadSecondary: '#EFEAFF', roadSecondaryBg: '#C8BDF3', roadPrimary: '#E4DBFF', roadPrimaryBg: '#B7A8EE', roadTrunk: '#D9CCFF', roadTrunkBg: '#A893EA',
  roadMotorway: '#BFA8FF', roadMotorwayBg: '#8F72E6', transitRail: '#B4BACB', transitSubway: '#B4BACB', pathFoot: '#C3C8D8', pathCycle: '#A9C6F2',
  boundary: '#9AA0C0', label: '#262B3B', labelHalo: '#FFFFFFE0', labelSymbol: '#4B63C9', labelHousenumber: '#8A90A8', labelWater: '#3F6FB5', ...POI,
};
const nuit = {
  background: '#12151C', land: '#12151C', water: '#0C2747', glacier: '#2A3040', natureWood: '#13291F', natureGrass: '#15271F', naturePark: '#142C21',
  natureAgriculture: '#151C1B', natureSand: '#25231B', natureRock: '#1B1E27', natureWetland: '#122825', natureLeisure: '#16261F',
  areaResidential: '#151922', areaCommercial: '#191823', areaIndustrial: '#171A22', areaWaste: '#1D1D1D', areaBurial: '#17231D', siteParking: '#1B1F29',
  building: '#1D222D', buildingBg: '#2A303E', roadStreet: '#2D3340', roadStreetBg: '#1A1E27', roadTertiary: '#343B4A', roadTertiaryBg: '#1A1E27',
  roadSecondary: '#3B3659', roadSecondaryBg: '#1F1B33', roadPrimary: '#463D70', roadPrimaryBg: '#231D3D', roadTrunk: '#524586', roadTrunkBg: '#28204A',
  roadMotorway: '#6A54B4', roadMotorwayBg: '#33286A', transitRail: '#3C4353', transitSubway: '#3C4353', pathFoot: '#333A49', pathCycle: '#2A4468',
  boundary: '#5A6080', label: '#E3E7F1', labelHalo: '#0B0D11D9', labelShield: '#0B0D11', labelSymbol: '#9DB2FF', labelHousenumber: '#6B7285', labelWater: '#7FB2FF',
  labelPoi: '#9BA3B2', labelPoiFood: '#F2A35E', labelPoiShop: '#7FB2FF', labelPoiHealth: '#FF8A94', labelPoiCulture: '#B79BFF', labelPoiNature: '#6FD39B',
};
const gras = { font: 'noto_sans_bold' };

for (const [nom, theme, colors] of [['jour', 'colorful', jour], ['nuit', 'colorful-dark', nuit]]) {
  const s = osm({ theme, colors, text: { language: 'fr', places: { capitals: gras, statecapitals: gras, cities: gras, towns: gras } } });
  // Les adresses des carreaux sont écrites ici : la carte n'a rien à demander avant de s'afficher.
  s.sources = { 'versatiles-shortbread': { type: 'vector', tiles: [`${T}/tiles/osm-vector/{z}/{x}/{y}`], minzoom: 0, maxzoom: 14, attribution: '© OpenStreetMap' } };
  // Les commerces se lisent plus tôt que dans le style d'origine, et sans les bancs, les poubelles ni les bornes d'incendie.
  s.layers = s.layers.filter((l) => l.id !== 'poi-emergency');
  for (const l of s.layers.filter((l) => l.id.startsWith('poi-'))) {
    const de = (...x) => ['interpolate', ['linear'], ['zoom'], ...x];
    Object.assign(l.layout, { 'icon-size': de(15, 0.6, 19, 1.1), 'text-size': de(16, 10.5, 20, 13), 'text-offset': [0, 0.9] });
    Object.assign(l.paint, { 'icon-opacity': de(15, 0, 15.5, 1), 'text-opacity': de(16, 0, 16.5, 1), 'text-halo-width': 1.3 });
    if (l.id === 'poi-amenity') l.filter = ['all', l.filter, ['!', ['in', ['get', 'amenity'], ['literal', ['bench', 'waste_basket', 'vending_machine', 'post_box', 'telephone', 'recycling', 'hunting_stand', 'shelter']]]]];
  }
  delete s.sky; delete s.projection; delete s.light; delete s.metadata;
  for (const d of ['../pc/ui/carte', '../android/app/src/main/assets/carte']) {
    mkdirSync(d, { recursive: true });
    // Les icônes sont rangées dans les applis : ce sont les « base » de sprites.tar.gz, publiées avec cette version du style. Le serveur peut renommer les siennes à tout moment.
    writeFileSync(`${d}/${nom}.json`, JSON.stringify({ ...s, sprite: d.includes('android') ? 'asset://carte/icones' : undefined, name: `Echo-maps, ${nom}` }).replaceAll('"base:', '"')); // sur le PC, maps.js ajoute l'adresse complète
    copyFileSync('types.json', `${d}/types.json`);
  }
}
