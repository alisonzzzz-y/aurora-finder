import type { Location } from '../../types/location'
import { useI18n } from '../../i18n'
import { InfoHint } from '../InfoHint'
import { storePlaceNames } from '../../api/placeNames'
import './PopularPlaces.css'
const places = [
  {id:6185377,name:'Yellowknife',zh:'耶洛奈夫',region:'Northwest Territories',subregion:'North Slave Region',country:'Canada',countryZh:'加拿大',latitude:62.45411,longitude:-114.37248,timezone:'America/Edmonton',source:'https://www.yellowknife.ca/weather-and-aurora-borealis'},
  {id:3413829,name:'Reykjavik',zh:'雷克雅未克',region:'Capital Region',subregion:'Reykjavíkurborg',country:'Iceland',countryZh:'冰岛',latitude:64.13548,longitude:-21.89541,timezone:'Atlantic/Reykjavik',source:'https://www.visiticeland.com/the-auroras/'},
  {id:2191562,name:'Dunedin',zh:'但尼丁',region:'Otago',subregion:'Dunedin City',country:'New Zealand',countryZh:'新西兰',latitude:-45.87416,longitude:170.50362,timezone:'Pacific/Auckland',source:'https://media.newzealand.com/home/natural-phenomena-in-new-zealand/'},
  {id:2163355,name:'Hobart',zh:'霍巴特',region:'Tasmania',subregion:'Hobart',country:'Australia',countryZh:'澳大利亚',latitude:-42.87936,longitude:147.3294,timezone:'Australia/Hobart',source:'https://production.tourismtasmania.com.au/experiences/stories/southern-lights/'},
]
// These names are already known, so choosing a place never shows another name first.
for (const place of places) {
  storePlaceNames(place.id, 'en', place)
  storePlaceNames(place.id, 'zh', { name: place.zh, region: '', subregion: '', country: place.countryZh })
}
export function PopularPlaces({ onSelect }: { onSelect: (place: Location) => void }) {
  const { language } = useI18n()
  const zh = language === 'zh'
  return <div className="popular-places" role="group" aria-label={zh ? '热门观测目的地' : 'Popular aurora destinations'}>
    <span className="popular-label">{zh ? '热门' : 'Popular'}<InfoHint>
      <p>{zh ? '根据当地官方旅游资料精选，非用户访问量排名，也不是今晚观测保证。市区光污染与具体观测点视野需另行确认。' : 'Selected from official destination guides, not ranked by visitor counts. This does not guarantee aurora tonight. City lights and sightlines vary.'}</p>
      <p>{zh ? '来源：' : 'Sources: '}{places.map((place, index) => <span key={place.id}>{index > 0 && ' · '}<a href={place.source} target="_blank" rel="noreferrer">{zh ? place.zh : place.name} ↗</a></span>)}</p>
    </InfoHint></span>
    {places.map(place => <button type="button" key={place.id} onClick={() => onSelect(place)}>{zh ? place.zh : place.name}</button>)}
  </div>
}
