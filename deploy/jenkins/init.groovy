import hudson.security.FullControlOnceLoggedInAuthorizationStrategy
import hudson.security.HudsonPrivateSecurityRealm
import jenkins.model.Jenkins
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition
import org.jenkinsci.plugins.workflow.job.WorkflowJob

def server = Jenkins.get()
if (!server.getItem('railguard')) {
    def password = System.getenv('RAILGUARD_JENKINS_PASSWORD')
    if (!password) throw new IllegalStateException('Set a local Jenkins bootstrap password')
    def realm = new HudsonPrivateSecurityRealm(false)
    realm.createAccount('demo-operator', password)
    server.setSecurityRealm(realm)
    def authorization = new FullControlOnceLoggedInAuthorizationStrategy()
    authorization.setAllowAnonymousRead(false)
    server.setAuthorizationStrategy(authorization)
    def job = server.createProject(WorkflowJob, 'railguard')
    job.setDefinition(new CpsFlowDefinition(new File('/var/jenkins_home/seed/Jenkinsfile').text, true))
    job.save()
    server.save()
}
