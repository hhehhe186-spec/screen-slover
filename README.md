# Screen Solver (Android + Gemini)

Ekranda üzən "AI" düyməsi var. Basanda ekran şəkli çəkilir, Gemini API-yə göndərilir
və cavab ekranın altındakı paneldə göstərilir.

## GitHub ilə APK qurmaq
1. GitHub-da yeni repo yaradın və bu faylların hamısını yükləyin (`main` branch).
2. **Actions** tabına keçin – "Build APK" avtomatik işə düşəcək (və ya "Run workflow").
3. Bitəndə run səhifəsinin altında **Artifacts → ScreenSolver-debug-apk** yükləyin, zip-dən `app-debug.apk` çıxarın.
4. Telefona quraşdırın (naməlum mənbələrdən quraşdırmaya icazə verin).

## İstifadə
1. https://aistudio.google.com/apikey ünvanından pulsuz Gemini API açarı alın.
2. Proqramı açın, açarı yazın → **Başlat**.
3. "Digər proqramların üstündə göstər" və ekran yazma icazələrini verin.
4. İstənilən proqramda "AI" düyməsinə basın. Düyməni sürüşdürmək olur.
5. Panelin sağındakı **Söndür** və ya bildirişdəki **Dayandır** ilə bağlayın.

Default model: `gemini-3.5-flash`. Model sahəsində başqa Gemini modeli yaza bilərsiniz.

## Avto-toxunma
"Cavaba avtomatik toxun" açıqdırsa, Gemini düzgün variantın koordinatını qaytarır və Əlçatımlılıq xidməti ora toxunur.
Settings → Accessibility → Screen Solver Toxunma → aktiv edin.
Android 13+ də düymə boz görünsə: Settings → Apps → Screen Solver → ⋮ → "Allow restricted settings".
Ekranı portret rejimində saxlayın.

## Tam avtomatik rejim
Başlat-dan 6 saniyə sonra proqram özü başlayır: ekran şəkli → Gemini → düzgün variana toxunma → cavabdan sonra 8 saniyə (panel gizli) gözləmə → "Yoxla/Davam" düyməsinə toxunma → təkrar.
Üzən düymə bu rejimdə başlat/dayandır düyməsidir (işləyəndə ■ göstərir). 3 dəfə ardıcıl toxunulacaq şey tapılmasa və ya xəta olsa dayanır. Maksimum 500 addım.

## Ardıcıllıq (tam avtomatik rejim)
1. **Həll fazası:** Gemini sualı həll edir və düzgün variantı seçir (variant aşağıda kəsilibsə, özü aşağı sürüşdürür).
2. Panel gizlənir, ayarlanan müddət (default 8 san) gözləyir.
3. **Continue fazası:** əvvəlcə Chrome-un öz elementləri arasında Continue/Next/Davam düyməsini axtarır (Əlçatımlılıq xidməti ilə), tapmasa Gemini ekran şəkli ilə axtarır.
4. Continue basıldıqdan sonra 3 san gözləyib yenidən 1-ci addıma qayıdır.

Dayandıqda panel Gemini-nin son cavabını (`[model: action=..., tap=...]`) göstərir, problemi görmək üçün.
