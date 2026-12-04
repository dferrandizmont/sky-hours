# Política de privacidad

*Última actualización: 2026-12-04 · Se aplica a Sky Hours (todas las versiones).*

Sky Hours es un fondo de pantalla animado para Android que dibuja diez cielos y los funde según la hora del día. Es software gratuito y de código abierto, y funciona por completo en tu dispositivo.

## Qué hace la app con tus datos

| Datos | Para qué | Adónde van |
| --- | --- | --- |
| Ubicación aproximada (opcional) | Solo si tocas «Usar mi ubicación» en el horario *Sol real*: calcular a qué hora sale y se pone el sol donde estás para que los cielos sigan el día real | Al tocar el botón, si aún no has dado el permiso de ubicación aproximada, Android te lo pide; nunca se pide la ubicación precisa ni la ubicación en segundo plano. La posición se lee una sola vez, en ese momento y con la app abierta: es la que da el sistema o, si no puede darla al momento, la última que conozca de la última hora. Si sales de la app antes de que llegue, la lectura se cancela. Se guardan solo la latitud y la longitud, en el almacenamiento privado de la app en tu dispositivo, junto con la etiqueta «Mi ubicación» (no una dirección). El fondo de pantalla usa después esas coordenadas guardadas para recalcular cada día la salida y la puesta del sol, sin volver a leer tu ubicación. **Nunca sale de tu dispositivo.** |
| Lugar automático (no necesita ningún permiso) | Que los cielos sigan el sol real desde el principio, sin pedirte la ubicación | La primera vez que abres la app, y mientras no elijas tú un horario, un modo o un lugar, la app toma de su base de ciudades incluida la ciudad más poblada de la zona horaria de tu sistema (por ejemplo, Madrid para Europe/Madrid). Guarda en el almacenamiento privado de la app su nombre con el país, su latitud y su longitud, el identificador de la zona horaria y una marca de que es automático, y la cambia si cambias de zona horaria. Si tu zona horaria no tiene ninguna ciudad en la base, no guarda ninguna (y borra la que hubiera). No lee tu ubicación ni consulta ningún servicio. En cuanto eliges un horario, un modo o un lugar, o tocas «Olvidar ubicación», la app deja de elegir y de cambiar la ciudad por ti. Si solo eliges un horario o un modo, la ciudad que ya estaba guardada se queda hasta que elijas otro lugar o toques «Olvidar ubicación». Nunca sale de tu dispositivo. |
| Ciudad que eliges en el buscador | La alternativa a la ubicación: calcular la salida y la puesta del sol en esa ciudad | La búsqueda se hace en tu dispositivo, en una base de ciudades incluida en la app (de [GeoNames](https://www.geonames.org), con licencia CC BY 4.0); no se consulta ningún servicio. Se guardan la latitud y la longitud de la ciudad y su nombre con el país, en el almacenamiento privado de la app. Nunca sale de tu dispositivo. |
| Ajustes | Recordar cómo quieres el fondo: modo automático o cielo fijo, horario elegido, las horas que cambies a mano, sol y luna, estrellas, degradado suave, transición al desbloquear, colores del sistema, pantalla de bloqueo y el cielo de su imagen fija, si ya viste la bienvenida y si ya has elegido tú un horario, un modo o un lugar | Se guardan en el almacenamiento privado de la app en tu dispositivo (ninguna otra app puede leerlos). Nunca se envían. |
| Reloj, fecha y zona horaria | Saber qué cielo toca en cada momento | Se leen del sistema y se usan en memoria. La zona horaria solo se guarda para el lugar automático (fila anterior). |
| Fondo de pantalla | Mostrar el cielo en la pantalla de inicio, en la de bloqueo o en las dos, animado o como imagen fija | El fondo animado se dibuja en tu dispositivo. Si eliges una imagen fija (para la pantalla de inicio, la de bloqueo o las dos), la app se la entrega a Android, que la guarda y la gestiona como cualquier otro fondo de pantalla. La imagen solo contiene el cielo dibujado. |

Para borrar el lugar guardado, toca «Olvidar ubicación» en la pantalla *Sol real*: borra las coordenadas, el nombre del lugar, la etiqueta «Mi ubicación» y, si el lugar era automático, su zona horaria y su marca, y el fondo vuelve al horario original. También puedes borrar los datos de la app desde los ajustes de Android; desinstalar la app borra todo lo que guarda. Elegir otra ciudad sustituye a las coordenadas anteriores. Quitar el permiso de ubicación impide nuevas lecturas, pero no borra el lugar que ya estaba guardado.

La posición aproximada la calcula el servicio de ubicación de Android con los ajustes de tu dispositivo. Si ese servicio usa redes Wi-Fi o móviles para calcularla (por ejemplo, la precisión de ubicación de Google), lo hace el sistema según sus propias condiciones; la app no le pasa ningún dato tuyo.

## Lo que la app no hace

- No tiene cuentas, ni anuncios, ni analítica, ni rastreadores, ni informes de fallos, ni bibliotecas de terceros que recojan datos.
- No declara el permiso `INTERNET` de Android, así que la app no tiene acceso a la red. Los únicos permisos que pide son poner el fondo de pantalla y, si tocas «Usar mi ubicación», la ubicación aproximada.
- No usa la ubicación en segundo plano ni la vigila: solo la lee cuando tú tocas el botón.
- En Android, la app pide a Android que excluya sus datos (los ajustes y el lugar guardado) de las copias de seguridad en la nube y de la transferencia a un dispositivo nuevo. Si cambias de móvil o reinstalas la app, tendrás que volver a elegir tu lugar.
- No comparte datos con nadie.

## Enlaces

En *Ajustes › Acerca de* hay enlaces a esta política de privacidad, al código fuente de la app en GitHub, a su licencia GPL-3.0, a la web de GeoNames y a la licencia Creative Commons de sus datos. Al tocarlos, el enlace se abre en otra app de tu dispositivo, normalmente tu navegador, y a partir de ahí se aplican las condiciones de esa web. «Enviar comentarios» abre tu app de correo con nuestra dirección y un asunto con el nombre y la versión de la app ya puestos (puedes cambiarlo); el mensaje solo sale si tú lo envías desde ella. La app en sí no envía nada.

## La web

La web [skyhours.mainshai.com](https://skyhours.mainshai.com/), donde se publica esta política, no usa analítica ni cookies. La sirve Cloudflare.

## Si nos escribes

La app no envía nada. El responsable del tratamiento es Daniel Mont Ferrandiz (DanielMF), España. Si escribes a [skyhours@mainshai.com](mailto:skyhours@mainshai.com), usamos tu dirección de correo, tu nombre si lo pones y lo que nos cuentes (incluido lo que adjuntes) para contestarte y resolver lo que nos preguntas. Si ejerces un derecho de protección de datos, tratamos tu solicitud para cumplir las obligaciones que nos impone el RGPD (art. 6.1.c). Si necesitamos conservar una conversación por una reclamación, lo hacemos por nuestro interés legítimo en formularla, ejercerla o defendernos frente a ella (art. 6.1.f), durante el tiempo necesario para ello. Por el camino intervienen estos proveedores:

- **Cloudflare** (Cloudflare, Inc., Estados Unidos) recibe tu mensaje en nuestro dominio y lo reenvía al momento a nuestro buzón. No conserva los mensajes una vez entregados, pero sí un registro técnico de cada reenvío (remitente, destinatario, asunto, fecha, comprobaciones de autenticación y resultado de la entrega). Nosotros podemos consultar ese registro durante 30 días; Cloudflare no publica cuánto tiempo lo conserva ni si se puede borrar antes. Si nos pides la supresión, trasladaremos también la solicitud a Cloudflare y te informaremos del resultado. Cloudflare trata el correo también en Estados Unidos.
- **Google** (Gmail; Google Ireland Limited) es el buzón donde leemos tu mensaje, guardamos nuestras respuestas y conservamos la conversación. Un filtro de Gmail envía una copia de los mensajes que recibimos a Proton. Google puede tratar estos datos también en Estados Unidos.
- **Proton** (Proton AG, Suiza) guarda esa copia de los mensajes que recibimos, como respaldo. Desde ahí no respondemos.
- **Resend** (Plus Five Five, Inc., Estados Unidos) envía nuestras respuestas: las escribimos en el programa de correo de nuestro ordenador y salen por su servidor de envío. Según su documentación, guarda en Estados Unidos el contenido de cada respuesta y su registro de envío durante 30 días y después los borra; no se pueden borrar antes salvo pidiéndoselo a Resend. Si nos pides la supresión, se lo pediremos también y te informaremos del resultado.

No añadimos a nuestras respuestas imágenes invisibles ni enlaces que registren si las abres o las pulsas: tenemos desactivado el seguimiento de aperturas y clics de Resend.

Para las consultas ordinarias, la base es nuestro interés legítimo en responderte. No añadimos tu dirección a listas de distribución. Guardamos la conversación en Gmail (y en el programa de correo de nuestro ordenador, que se sincroniza con Gmail) y la copia en Proton como máximo un año desde el último mensaje de la conversación, salvo que necesitemos conservarlas más tiempo para atender una reclamación. Hacemos una limpieza cada tres meses y en cada una borramos lo que cumpliría el año antes de la siguiente. Si dejamos de usar alguno de esos servicios, borramos lo que haya en él. Si nos pides que borremos tus mensajes antes y procede la supresión, los borramos de todos ellos. Si debemos conservar algún dato, te explicaremos cuál y por qué.

Cloudflare, Google y Resend pueden tratar datos en Estados Unidos. Cloudflare, Inc. y Google LLC están adheridas al Marco de Privacidad de Datos UE-EE. UU. (decisión de adecuación de la Comisión Europea de 10 de julio de 2023); el acuerdo de tratamiento de datos de Cloudflare incluye además cláusulas contractuales tipo. El acuerdo de tratamiento de datos de Resend incluye las cláusulas contractuales tipo de la Comisión Europea, y Resend declara estar adherida también al Marco de Privacidad de Datos UE-EE. UU. Proton está en Suiza, país con decisión de adecuación de la Comisión Europea.

Puedes escribir a skyhours@mainshai.com para acceder a tus datos, rectificarlos, solicitar su supresión o la limitación del tratamiento, u oponerte al tratamiento basado en nuestro interés legítimo. También puedes reclamar ante la Agencia Española de Protección de Datos.

Si abres una incidencia en el repositorio del proyecto en GitHub, lo que escribas es público y se aplica la política de privacidad de GitHub.

## Menores

La app no recoge datos personales de nadie, incluidos los menores. Si tienes menos de 14 años y quieres escribirnos, pide a tu madre, tu padre o tu tutor que lo haga por ti.

## Cambios y contacto

Esta política se publica en [skyhours.mainshai.com/privacy](https://skyhours.mainshai.com/privacy/). Los cambios aparecerán ahí y en las notas de cada versión. Si tienes dudas, escribe a [skyhours@mainshai.com](mailto:skyhours@mainshai.com).
