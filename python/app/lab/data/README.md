# Standart test setleri

Deneylerin tekrar üretilebilmesi için dosyalar olduğu gibi (değiştirilmeden) saklanır.

| Klasör | Set | Kaynak | İçerik |
|---|---|---|---|
| `cvrp/` | Augerat ve ark. (1995), A seti — 27 CVRP örneği, 31–79 müşteri | CVRPLIB, PUC-Rio (`galgos.inf.puc-rio.br/cvrplib`) | `*.vrp` örnek (TSPLIB biçimi), `*.sol` en iyi bilinen çözüm; A setinin hepsi kanıtlı optimumdur |
| `solomon/` | Solomon (1987) — 56 VRPTW örneği, 100 müşteri (C1, C2, R1, R2, RC1, RC2) | SINTEF TOP (`sintef.no/projectweb/top/vrptw`) | `*.txt` örnek; `bks.json` en iyi bilinen çözümün araç sayısı ve mesafesi (SINTEF 100 müşteri tablosu, Aralık 2026) |

Notlar:
- CVRPLIB mesafesi TSPLIB `EUC_2D` kuralıdır: Öklid mesafesinin en yakın tamsayıya yuvarlanması.
- Solomon mesafesi yuvarlanmamış Öklid mesafesidir; yol süresi mesafeye eşittir. En iyi bilinen
  çözümler hiyerarşik amaçla bulunmuştur: önce araç sayısı, sonra mesafe.
- `bks.json`'da r111, r205 ve rc101 için SINTEF'in notlu satırları (yuvarlama düzeltmeli değerler) kullanıldı.
