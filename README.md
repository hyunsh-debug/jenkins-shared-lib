# WAS 빌드/배포 파이프라인
1. 소스코드 패키징 후 서버로 전송.
2. 첫번째 서버에 배포 후 재기동
3. 헬스체크
4. 헬스체크 정상일 경우, 나머지 서버에 배포 후 재기동  
   헬스체크 비정상일 경우, 원복 후 파이프라인 중지

|변수|타입|필수/옵션|디폴트|설명|비고|
|:-----|:-----|:-----|:-----|:----|:----|
|agent|String|옵션|master|Job을 수행할 Agent명을 명시||
|jdk|String|옵션|jdk1.8.0_231|빌드에 사용할 jdk버전|jenkins관리-> Global Tool Configuration 설정 필요|
|maven|String|옵션|maven_3_8_1|빌드에 사용할 maven버전|jenkins관리-> Global Tool Configuration 설정 필요|
|gitUrl|String|필수||소스코드 Git 주소||
|gitCredentialsId|String|필수||소스코드 Git Credential Id|jenkins관리-> Manage Credentials 설정 필요|
|gitBranch|String|필수||소스코드 Git 브랜치||
|deployList|List|필수||배포서버정보|example 참고(instance와 instancePort 개수 동일)|
|target|String|필수||배포파일명||
|packaging|String|옵션|war|배포확장자|현재는 war만 지원|
|homePath|String|필수||배포서버의 홈 디렉토리 경로||
|deployPath|String|필수||배포디렉토리 경로||
|startSh|String|옵션|start.sh|WAS 기동 쉘 파일명(경로가 아닌 파일명만 기입)||
|stopSh|String|옵션|stop.sh|WAS 중지 쉘 파일명(경로가 아닌 파일명만 기입)||
|startWaitTime|String|옵션|2000|WAS 기동 후 헬스체크전까지 대기시간(millisecond)||
|restartWaitTime|String|옵션|3000|WAS stop 후 start전까지 대기시간(millisecond)||



### example
1. 젠킨스 새로운item 
2. Pipeline 선택 후 Job 생성
3. Pipeline Script 아래 예제처럼 작성

```
/**
host: war파일 전송 서버
user: host서버의 sftp 로그인ID
passwd: host서버의 sftp 로그인PWD
instance: 인스턴스 경로(CATALINA_BASE) //List지원(ex. instance: 'test1_11, test1_12')
instancePort: 인스턴스에서 사용할 포트 //List지원(ex. instancePort: '8080, 8090')
*instance와instancePort 개수는 동일해야 함.

*/
@Library('commons@master') _

wasDeploy   //agent : 'master' //Optional(default: master),
            jdk : 'zulu17.40.19',
            // maven : 'maven_3_8_1', //Optional(default: maven_3_8_1)
            gitUrl : 'git@x.x.x.x:test/eai.git',
            gitCredentialsId : 'sa_git_ssh',
            gitBranch : 'master',
            deployList : [
                [ user: 'test1', password: 'test1@123', host: 'x.x.x.11', instance: 'test1_11', instancePort: '8080' ],
                [ user: 'test1', password: 'test1@123', host: 'x.x.x.12', instance: 'test1_21', instancePort: '8080' ]
            ],
            target : 'eai-0.0.1-SNAPSHOT',
            //packaging : 'war', //Optional(default: war)
            homePath : '/sw/home/test1',
            deployPath : '/sw/home/test1/webroot/ROOT'
            // startSh : 'start.sh' //Optional(default: start.sh)
            // stopSh : 'stop.sh' //Optional(default: stop.sh)
            // startWaitTime : '5000' //Optional(default: 2000)
            // restartWaitTime : '5000' //Optional(default: 3000)
```


# Root/Chain 변경 패치
java6,7 cacerts에 루트체인 인증서 추가

### example
```
/**
profile: 환경구분 (~/resources/inventories/{profile}/was.yml 서버 정보 입력)
cert: 추가할 인증서 목록(해당 인증서는 ~/resources/etc/cacerts 디렉토리에 존재해야 한다)
host: 패치 대상 서버(~/resources/inventories/{profile}/was.yml에 존재하는 호스트명 ex. user1)
*/

@Library('commons@master') _

javaCertPatch   profile : 'dev',
                cert : [
                        'DigiCertGlobalRootG2.crt'
                        // , 'RootCA_USERTrust_new.crt'
                        ],
                // host : 'all'
                host : ['user1']
```